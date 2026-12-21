package com.carhub.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.location.LocationListenerCompat
import com.carhub.app.domain.NavProgress
import com.carhub.app.domain.NavRoute
import com.carhub.app.domain.OsrmNavigationEngine
import com.carhub.app.ui.components.hasLocationPermission
import com.carhub.app.ui.components.isValidCoordinate
import com.carhub.app.ui.components.resolveCurrentGpsLocation
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class NavStatus { IDLE, ROUTING, ACTIVE, ARRIVED, ERROR }

data class NavigationState(
    val status: NavStatus = NavStatus.IDLE,
    val destLat: Double? = null,
    val destLng: Double? = null,
    val destLabel: String = "",
    val route: NavRoute? = null,
    val progress: NavProgress? = null,
    val message: String? = null,
    /** Bumped on every new/rerouted route so map renderers only redraw the polyline when it changes. */
    val routeVersion: Int = 0,
) {
    val isNavigating: Boolean get() = status == NavStatus.ROUTING || status == NavStatus.ACTIVE
}

/**
 * Single in-app OSRM navigation session shared by the head-unit/phone map and Android Auto.
 * Runs its own GPS listener only while navigating, re-routes when off-route, and auto-clears after arrival.
 */
object CarHubNavigator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(NavigationState())
    val state: StateFlow<NavigationState> = _state.asStateFlow()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private var appContext: Context? = null
    private var routeJob: Job? = null
    private var clearJob: Job? = null
    private var lastRouteAtMs = 0L
    private var offRouteStreak = 0
    private var listenersActive = false
    private var nativeListener: LocationListenerCompat? = null
    private var gmsCallback: LocationCallback? = null

    fun start(
        context: Context,
        destLat: Double,
        destLng: Double,
        label: String,
        fromLat: Double? = null,
        fromLng: Double? = null,
    ) {
        if (!isValidCoordinate(destLat, destLng)) return
        val ctx = context.applicationContext
        appContext = ctx
        clearJob?.cancel()
        _state.value = NavigationState(
            status = NavStatus.ROUTING,
            destLat = destLat,
            destLng = destLng,
            destLabel = label.ifBlank { "จุดหมาย" },
            message = "กำลังคำนวณเส้นทาง...",
            routeVersion = _state.value.routeVersion,
        )
        offRouteStreak = 0
        routeJob?.cancel()
        routeJob = scope.launch {
            val origin = resolveOrigin(ctx, fromLat, fromLng)
            if (origin == null) {
                _state.value = _state.value.copy(
                    status = NavStatus.ERROR,
                    message = "ไม่พบตำแหน่ง GPS ปัจจุบัน — เปิด GPS แล้วลองอีกครั้ง",
                )
                return@launch
            }
            fetchAndApplyRoute(origin.first, origin.second)
        }
        withMain { startLocationUpdates(ctx) }
    }

    fun stop() {
        routeJob?.cancel()
        clearJob?.cancel()
        withMain { stopLocationUpdates() }
        _state.value = NavigationState(routeVersion = _state.value.routeVersion + 1)
    }

    /** Feeds an external GPS fix (e.g. trip recorder / map standby listener) into the session. */
    fun updatePosition(lat: Double, lng: Double) {
        if (!isValidCoordinate(lat, lng)) return
        val current = _state.value
        val route = current.route ?: return
        if (current.status != NavStatus.ACTIVE) return
        val progress = OsrmNavigationEngine.computeProgress(route, lat, lng)
        if (progress.arrived) {
            _state.value = current.copy(status = NavStatus.ARRIVED, progress = progress, message = "ถึง ${current.destLabel} แล้ว")
            withMain { stopLocationUpdates() }
            clearJob?.cancel()
            clearJob = scope.launch {
                delay(20_000L)
                if (_state.value.status == NavStatus.ARRIVED) stop()
            }
            return
        }
        _state.value = current.copy(progress = progress, message = null)
        offRouteStreak = if (progress.offRouteM > OsrmNavigationEngine.OFF_ROUTE_THRESHOLD_M) offRouteStreak + 1 else 0
        val now = System.currentTimeMillis()
        if (offRouteStreak >= 2 && now - lastRouteAtMs >= 15_000L && routeJob?.isActive != true) {
            offRouteStreak = 0
            _state.value = _state.value.copy(message = "ออกนอกเส้นทาง — กำลังคำนวณใหม่...")
            routeJob = scope.launch { fetchAndApplyRoute(lat, lng) }
        }
    }

    private suspend fun fetchAndApplyRoute(fromLat: Double, fromLng: Double) {
        val s = _state.value
        val dLat = s.destLat ?: return
        val dLng = s.destLng ?: return
        lastRouteAtMs = System.currentTimeMillis()
        val route = runCatching {
            val req = Request.Builder()
                .url(OsrmNavigationEngine.buildRouteUrl(fromLat, fromLng, dLat, dLng))
                .header("User-Agent", "CarHub-Android/1.5 (personal OSRM navigation)")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else OsrmNavigationEngine.parseRoute(resp.body?.string().orEmpty())
            }
        }.getOrNull()

        val latest = _state.value
        if (latest.destLat != dLat || latest.destLng != dLng || latest.status == NavStatus.IDLE) return
        if (route == null) {
            _state.value = latest.copy(
                status = if (latest.route != null) NavStatus.ACTIVE else NavStatus.ERROR,
                message = "เชื่อมต่อ OSRM ไม่ได้ — ตรวจสอบอินเทอร์เน็ตแล้วลองใหม่",
            )
            return
        }
        _state.value = latest.copy(
            status = NavStatus.ACTIVE,
            route = route,
            progress = OsrmNavigationEngine.computeProgress(route, fromLat, fromLng),
            message = null,
            routeVersion = latest.routeVersion + 1,
        )
    }

    private suspend fun resolveOrigin(ctx: Context, fromLat: Double?, fromLng: Double?): Pair<Double, Double>? {
        if (fromLat != null && fromLng != null && isValidCoordinate(fromLat, fromLng)) return fromLat to fromLng
        val drive = LiveDriveBus.activeDrive.value
        val dLat = drive.lastLat
        val dLng = drive.lastLng
        if (dLat != null && dLng != null && isValidCoordinate(dLat, dLng)) return dLat to dLng
        if (!hasLocationPermission(ctx)) return null
        val loc = runCatching { resolveCurrentGpsLocation(ctx) }.getOrNull() ?: return null
        return if (isValidCoordinate(loc.latitude, loc.longitude)) loc.latitude to loc.longitude else null
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates(ctx: Context) {
        if (listenersActive || !hasLocationPermission(ctx)) return
        val lm = runCatching { ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager }.getOrNull()
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) = updatePosition(location.latitude, location.longitude)
        }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { updatePosition(it.latitude, it.longitude) }
            }
        }
        runCatching { lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 3f, listener, Looper.getMainLooper()) }
        val secondary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else LocationManager.NETWORK_PROVIDER
        runCatching { lm?.requestLocationUpdates(secondary, 2000L, 5f, listener, Looper.getMainLooper()) }
        runCatching {
            LocationServices.getFusedLocationProviderClient(ctx).requestLocationUpdates(
                LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateDistanceMeters(3f).build(),
                callback,
                Looper.getMainLooper(),
            )
        }
        nativeListener = listener
        gmsCallback = callback
        listenersActive = true
    }

    private fun stopLocationUpdates() {
        val ctx = appContext ?: return
        nativeListener?.let { l ->
            runCatching { (ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(l) }
        }
        gmsCallback?.let { cb -> runCatching { LocationServices.getFusedLocationProviderClient(ctx).removeLocationUpdates(cb) } }
        nativeListener = null
        gmsCallback = null
        listenersActive = false
    }

    private fun withMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else scope.launch { withContext(Dispatchers.Main) { block() } }
    }
}
