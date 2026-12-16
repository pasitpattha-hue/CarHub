package com.carhub.app.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.carhub.app.service.LiveDriveBus
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

fun isDeviceLocationEnabled(context: Context): Boolean {
    return runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@runCatching false
        LocationManagerCompat.isLocationEnabled(lm)
    }.getOrDefault(false)
}

fun requiredGpsPermissions(): Array<String> {
    val list = mutableListOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return list.toTypedArray()
}

fun isValidCoordinate(lat: Double, lng: Double): Boolean {
    if (!lat.isFinite() || !lng.isFinite()) return false
    if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
    return abs(lat) >= 0.0001 || abs(lng) >= 0.0001
}

fun computeBearingDegrees(fromLat: Double, fromLng: Double, toLat: Double, toLng: Double): Float {
    val phi1 = Math.toRadians(fromLat)
    val phi2 = Math.toRadians(toLat)
    val dLambda = Math.toRadians(toLng - fromLng)
    val y = sin(dLambda) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
    val theta = Math.toDegrees(atan2(y, x))
    return (((theta % 360.0) + 360.0) % 360.0).toFloat()
}

fun smoothHeadingDegrees(currentDeg: Float?, targetDeg: Float, alpha: Float = 0.35f): Float {
    val normalizedTarget = ((targetDeg % 360f) + 360f) % 360f
    if (currentDeg == null || !currentDeg.isFinite()) return normalizedTarget
    val normalizedCurrent = ((currentDeg % 360f) + 360f) % 360f
    val diff = ((normalizedTarget - normalizedCurrent + 540f) % 360f) - 180f
    val next = normalizedCurrent + alpha * diff
    return ((next % 360f) + 360f) % 360f
}

fun openAppPermissionSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

fun openDeviceLocationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

internal fun nativeLocationProviderOrder(): List<String> = buildList {
    add(LocationManager.GPS_PROVIDER)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(LocationManager.FUSED_PROVIDER)
    }
    add(LocationManager.NETWORK_PROVIDER)
}

@SuppressLint("MissingPermission")
private fun findBestLastKnownLocation(lm: LocationManager?): Location? {
    if (lm == null) return null
    val providers = buildList {
        addAll(nativeLocationProviderOrder())
        add(LocationManager.PASSIVE_PROVIDER)
    }.distinct()
    val candidates = providers.mapNotNull { provider ->
        runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
    }.filter { isValidCoordinate(it.latitude, it.longitude) }
    return candidates.maxByOrNull { loc ->
        val gpsBonus = if (loc.provider == LocationManager.GPS_PROVIDER) 30_000L else 0L
        loc.time + gpsBonus
    }
}

@SuppressLint("MissingPermission")
private suspend fun requestNativeCurrentLocation(
    context: Context,
    lm: LocationManager,
    provider: String,
    timeoutMs: Long,
): Location? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        val cancellationSignal = CancellationSignal()
        cont.invokeOnCancellation { cancellationSignal.cancel() }
        runCatching {
            LocationManagerCompat.getCurrentLocation(
                lm,
                provider,
                cancellationSignal,
                ContextCompat.getMainExecutor(context),
            ) { loc ->
                if (cont.isActive) {
                    val validLoc = loc?.takeIf { isValidCoordinate(it.latitude, it.longitude) }
                    cont.resume(validLoc)
                }
            }
        }.onFailure {
            if (cont.isActive) cont.resume(null)
        }
    }
}

@SuppressLint("MissingPermission")
suspend fun resolveCurrentGpsLocation(context: Context): Location? {
    if (!hasLocationPermission(context)) return null

    val lm = runCatching {
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }.getOrNull()

    val recentNativeGps = runCatching {
        lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
    }.getOrNull()?.takeIf { loc ->
        isValidCoordinate(loc.latitude, loc.longitude) &&
            (System.currentTimeMillis() - loc.time) in 0L..20_000L
    }
    if (recentNativeGps != null) return recentNativeGps

    val fused = withTimeoutOrNull(3500L) {
        suspendCancellableCoroutine<Location?> { cont ->
            runCatching {
                val client = LocationServices.getFusedLocationProviderClient(context)
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { loc ->
                        val validLoc = loc?.takeIf { isValidCoordinate(it.latitude, it.longitude) }
                        if (validLoc != null) {
                            if (cont.isActive) cont.resume(validLoc)
                        } else {
                            runCatching {
                                client.lastLocation
                                    .addOnSuccessListener { last ->
                                        val validLast = last?.takeIf { isValidCoordinate(it.latitude, it.longitude) }
                                        if (cont.isActive) cont.resume(validLast)
                                    }
                                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                            }.onFailure {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    }
                    .addOnFailureListener {
                        runCatching {
                            client.lastLocation
                                .addOnSuccessListener { last ->
                                    val validLast = last?.takeIf { isValidCoordinate(it.latitude, it.longitude) }
                                    if (cont.isActive) cont.resume(validLast)
                                }
                                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }
    if (fused != null) return fused

    if (lm != null) {
        val enabledProviders = nativeLocationProviderOrder().filter { provider ->
            runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
        }
        val activeCandidates = enabledProviders.ifEmpty { listOf(LocationManager.GPS_PROVIDER) }
        val perProviderTimeout = if (activeCandidates.size == 1) 4000L else 2200L
        for (provider in activeCandidates) {
            val activeFix = requestNativeCurrentLocation(context, lm, provider, perProviderTimeout)
            if (activeFix != null) return activeFix
        }
    }

    val lastKnown = findBestLastKnownLocation(lm)
    if (lastKnown != null) return lastKnown

    val live = LiveDriveBus.activeDrive.value
    val lat = live.lastLat
    val lng = live.lastLng
    if (lat != null && lng != null && isValidCoordinate(lat, lng)) {
        return Location("carhub_live_drive").apply {
            latitude = lat
            longitude = lng
        }
    }
    return null
}
