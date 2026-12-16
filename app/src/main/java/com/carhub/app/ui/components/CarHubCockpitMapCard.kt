package com.carhub.app.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.location.LocationListenerCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

private data class CockpitPlaceResult(
    val displayName: String,
    val lat: Double,
    val lng: Double,
)

private val cockpitMapHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

private val cockpitTileCache = LruCache<String, ByteArray>(96)

/**
 * Full-height right-pane live GPS map card for the RHD Android Auto Coolwalk Cockpit
 * (closest to the right-hand-drive driver). Zero API key required (OpenStreetMap tiles).
 */
@Composable
fun CarHubCockpitMapCard(
    liveLat: Double?,
    liveLng: Double?,
    liveHeadingDeg: Float? = null,
    activeParkingLat: Double?,
    activeParkingLng: Double?,
    activeParkingLabel: String?,
    speedKmh: Double,
    onSwitchToAnalytics: () -> Unit,
    minimalOverlay: Boolean = false,
    hasLocationPermission: Boolean = true,
    isLocationEnabled: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    onOpenLocationSettings: () -> Unit = {},
    onStandbySpeedChange: ((Double) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDarkMap = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    var carLat by remember { mutableDoubleStateOf(liveLat ?: activeParkingLat ?: 13.7563) }
    var carLng by remember { mutableDoubleStateOf(liveLng ?: activeParkingLng ?: 100.5018) }
    var carHeadingDeg by remember { mutableFloatStateOf(liveHeadingDeg ?: 0f) }
    var headingUpMode by rememberSaveable { mutableStateOf(true) }
    var hasRealGpsFix by remember {
        mutableStateOf(liveLat != null && liveLng != null && isValidCoordinate(liveLat, liveLng))
    }
    var destLat by remember { mutableStateOf<Double?>(null) }
    var destLng by remember { mutableStateOf<Double?>(null) }
    var destLabel by remember { mutableStateOf<String?>(null) }
    var followCar by remember { mutableStateOf(true) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<CockpitPlaceResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var mapWebViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(liveLat, liveLng, liveHeadingDeg) {
        if (liveLat != null && liveLng != null && isValidCoordinate(liveLat, liveLng)) {
            carLat = liveLat
            carLng = liveLng
            hasRealGpsFix = true
        }
        if (liveHeadingDeg != null && liveHeadingDeg.isFinite()) {
            carHeadingDeg = liveHeadingDeg
        }
    }

    // Immediate fix lookup when permission or location toggle changes
    LaunchedEffect(hasLocationPermission, isLocationEnabled, liveLat, liveLng) {
        if (hasLocationPermission && (liveLat == null || liveLng == null)) {
            val loc = resolveCurrentGpsLocation(context)
            if (loc != null && isValidCoordinate(loc.latitude, loc.longitude)) {
                carLat = loc.latitude
                carLng = loc.longitude
                hasRealGpsFix = true
                if (loc.hasBearing() && (!loc.hasSpeed() || loc.speed >= 1.0f)) {
                    carHeadingDeg = smoothHeadingDegrees(carHeadingDeg, loc.bearing)
                }
                if (loc.hasSpeed()) {
                    onStandbySpeedChange?.invoke((loc.speed * 3.6).coerceAtLeast(0.0))
                }
            }
        }
    }

    // Lightweight dual-provider standby GPS listener while parked/idle on head unit
    @SuppressLint("MissingPermission")
    DisposableEffect(context, hasLocationPermission, isLocationEnabled, liveLat == null || liveLng == null) {
        val shouldListen = hasLocationPermission && isLocationEnabled && (liveLat == null || liveLng == null)
        if (!shouldListen) {
            onDispose { }
        } else {
            val lm = runCatching { context.getSystemService(android.content.Context.LOCATION_SERVICE) as? LocationManager }.getOrNull()
            val fusedClient = runCatching { LocationServices.getFusedLocationProviderClient(context) }.getOrNull()
            var prevStandbyLat: Double? = null
            var prevStandbyLng: Double? = null

            fun acceptStandbyFix(loc: Location) {
                if (!isValidCoordinate(loc.latitude, loc.longitude)) return
                val pLat = prevStandbyLat
                val pLng = prevStandbyLng
                val distM = if (pLat != null && pLng != null) {
                    com.carhub.app.domain.ParkingAndGeofenceEngine.distanceMeters(pLat, pLng, loc.latitude, loc.longitude)
                } else {
                    0.0
                }
                val speedKmhVal = if (loc.hasSpeed()) (loc.speed * 3.6).coerceAtLeast(0.0) else 0.0
                val candidateBearing: Float? = when {
                    loc.hasBearing() && (!loc.hasSpeed() || loc.speed >= 1.0f) -> loc.bearing
                    pLat != null && pLng != null && distM >= 5.0 -> computeBearingDegrees(pLat, pLng, loc.latitude, loc.longitude)
                    else -> null
                }
                if (candidateBearing != null && (speedKmhVal >= 3.5 || distM >= 5.0)) {
                    carHeadingDeg = smoothHeadingDegrees(carHeadingDeg, candidateBearing)
                }
                prevStandbyLat = loc.latitude
                prevStandbyLng = loc.longitude
                carLat = loc.latitude
                carLng = loc.longitude
                hasRealGpsFix = true
                if (loc.hasSpeed()) {
                    onStandbySpeedChange?.invoke(speedKmhVal)
                }
            }

            val nativeListener = object : LocationListenerCompat {
                override fun onLocationChanged(location: Location) {
                    acceptStandbyFix(location)
                }
            }
            val gmsCallback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let(::acceptStandbyFix)
                }
            }

            runCatching {
                lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 5f, nativeListener, Looper.getMainLooper())
            }
            val secondaryProvider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                LocationManager.FUSED_PROVIDER
            } else {
                LocationManager.NETWORK_PROVIDER
            }
            runCatching {
                lm?.requestLocationUpdates(secondaryProvider, 5000L, 10f, nativeListener, Looper.getMainLooper())
            }
            val gmsRequest = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 5000L)
                .setMinUpdateDistanceMeters(5f)
                .build()
            runCatching {
                fusedClient?.requestLocationUpdates(gmsRequest, gmsCallback, Looper.getMainLooper())
            }

            onDispose {
                runCatching { lm?.removeUpdates(nativeListener) }
                runCatching { fusedClient?.removeLocationUpdates(gmsCallback) }
            }
        }
    }

    LaunchedEffect(
        carLat,
        carLng,
        carHeadingDeg,
        headingUpMode,
        destLat,
        destLng,
        activeParkingLat,
        activeParkingLng,
        followCar,
        mapWebViewRef,
    ) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val dLatStr = destLat?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
        val dLngStr = destLng?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
        val pLatStr = activeParkingLat?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
        val pLngStr = activeParkingLng?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
        val js = String.format(
            Locale.US,
            "if (window.updateCockpitMap) window.updateCockpitMap(%.6f, %.6f, %s, %s, %s, %s, %s, %.2f, %s);",
            carLat,
            carLng,
            dLatStr,
            dLngStr,
            pLatStr,
            pLngStr,
            if (followCar) "true" else "false",
            carHeadingDeg,
            if (headingUpMode) "true" else "false",
        )
        webView.evaluateJavascript(js, null)
    }

    LaunchedEffect(isDarkMap, mapWebViewRef) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val jsTheme = if (isDarkMap) "true" else "false"
        webView.evaluateJavascript("if (window.setCockpitMapTheme) window.setCockpitMapTheme($jsTheme);", null)
    }

    fun triggerSearch() {
        val q = searchQuery.trim()
        if (q.isBlank()) return
        isSearching = true
        scope.launch {
            val found = searchCockpitPlacesNominatim(q)
            isSearching = false
            searchResults = found
        }
    }

    fun openExternalNavigation(targetLat: Double, targetLng: Double) {
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$targetLat,$targetLng"))
            .setPackage("com.google.android.apps.maps")
        runCatching { context.startActivity(navIntent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$targetLat,$targetLng?q=$targetLat,$targetLng")))
            }
        }
    }

    fun handleRecenterClick() {
        if (!hasLocationPermission) {
            onRequestLocationPermission()
            return
        }
        if (!isLocationEnabled) {
            onOpenLocationSettings()
            return
        }
        followCar = true
        scope.launch {
            val fresh = resolveCurrentGpsLocation(context)
            if (fresh != null && isValidCoordinate(fresh.latitude, fresh.longitude)) {
                carLat = fresh.latitude
                carLng = fresh.longitude
                hasRealGpsFix = true
                if (fresh.hasSpeed()) {
                    onStandbySpeedChange?.invoke((fresh.speed * 3.6).coerceAtLeast(0.0))
                }
            }
            val targetLat = fresh?.latitude ?: carLat
            val targetLng = fresh?.longitude ?: carLng
            mapWebViewRef?.evaluateJavascript(
                String.format(Locale.US, "window.focusCockpitPoint && window.focusCockpitPoint(%.6f, %.6f);", targetLat, targetLng),
                null,
            )
        }
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompactMap = maxHeight < 420.dp

            CockpitSlippyMapWebView(
                initialLat = carLat,
                initialLng = carLng,
                isDarkMap = isDarkMap,
                onWebViewReady = { mapWebViewRef = it },
                onUserPanned = { followCar = false },
            )

            // Top Search & Analytics Toggle Bar (hidden in minimal 4-row Split-Screen mode)
            if (!minimalOverlay) Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(if (isCompactMap) 8.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "ค้นหาสถานที่ / ปั๊ม...",
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 13.sp,
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (isSearching) {
                                    Box(
                                        modifier = Modifier.size(36.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    }
                                } else {
                                    IconButton(
                                        onClick = { triggerSearch() },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(Icons.Default.Search, contentDescription = "ค้นหา", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }

                        FilledTonalButton(
                            onClick = onSwitchToAnalytics,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("สถิติ", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                if (searchResults.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            searchResults.forEach { place ->
                                Text(
                                    text = place.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            destLat = place.lat
                                            destLng = place.lng
                                            destLabel = place.displayName.substringBefore(",").trim()
                                            followCar = false
                                            searchResults = emptyList()
                                            mapWebViewRef?.evaluateJavascript(
                                                String.format(
                                                    Locale.US,
                                                    "window.focusCockpitPoint && window.focusCockpitPoint(%.6f, %.6f);",
                                                    place.lat,
                                                    place.lng,
                                                ),
                                                null,
                                            )
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }

                if (!hasLocationPermission || !isLocationEnabled || !hasRealGpsFix) {
                    CockpitGpsStatusBannerPill(
                        hasLocationPermission = hasLocationPermission,
                        isLocationEnabled = isLocationEnabled,
                        isDarkMap = isDarkMap,
                        onRequestLocationPermission = onRequestLocationPermission,
                        onOpenLocationSettings = onOpenLocationSettings,
                    )
                }
            }

            if (minimalOverlay) {
                // Ultra-clean 4-Row Cockpit Map Overlay: Top-Left Speed Pill + Top-Right GPS warning (if needed) + Bottom-Right Recenter
                Surface(
                    color = if (isDarkMap) Color(0xCC0F172A) else Color(0xE6FFFFFF),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                ) {
                    Text(
                        text = "${speedKmh.toInt()} km/h",
                        color = if (isDarkMap) Color.White else Color(0xFF0F172A),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                if (!hasLocationPermission || !isLocationEnabled || !hasRealGpsFix) {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        CockpitGpsStatusBannerPill(
                            hasLocationPermission = hasLocationPermission,
                            isLocationEnabled = isLocationEnabled,
                            isDarkMap = isDarkMap,
                            onRequestLocationPermission = onRequestLocationPermission,
                            onOpenLocationSettings = onOpenLocationSettings,
                        )
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = { headingUpMode = !headingUpMode },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (headingUpMode) Icons.Default.Navigation else Icons.Default.Explore,
                            contentDescription = if (headingUpMode) "แผนที่ตามหัวรถ" else "แผนที่ทิศเหนือ",
                            tint = if (headingUpMode) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = ::handleRecenterClick,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.CenterFocusStrong, contentDescription = "กลับตำแหน่งรถ", modifier = Modifier.size(18.dp))
                    }
                }
            } else {
            // Bottom-Left Destination / Parking Info Banner
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (destLat != null && destLng != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = destLabel ?: "จุดหมาย",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Button(
                                onClick = { openExternalNavigation(destLat!!, destLng!!) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(38.dp),
                            ) {
                                Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("นำทาง", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Surface(
                    color = Color(0xCC0F172A),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = "${speedKmh.toInt()} km/h • ${String.format(Locale.US, "%.4f, %.4f", carLat, carLng)}",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            // Bottom-Right Floating Touch Controls (closest to RHD driver, 2 compact rows)
            val btnSize = if (isCompactMap) 40.dp else 46.dp
            val iconSize = if (isCompactMap) 20.dp else 22.dp
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalIconButton(
                        onClick = { mapWebViewRef?.evaluateJavascript("window.cockpitZoom && window.cockpitZoom(-1);", null) },
                        modifier = Modifier.size(btnSize),
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "ซูมออก", modifier = Modifier.size(iconSize))
                    }
                    FilledTonalIconButton(
                        onClick = { mapWebViewRef?.evaluateJavascript("window.cockpitZoom && window.cockpitZoom(1);", null) },
                        modifier = Modifier.size(btnSize),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "ซูมเข้า", modifier = Modifier.size(iconSize))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalIconButton(
                        onClick = { headingUpMode = !headingUpMode },
                        modifier = Modifier.size(btnSize),
                    ) {
                        Icon(
                            imageVector = if (headingUpMode) Icons.Default.Navigation else Icons.Default.Explore,
                            contentDescription = if (headingUpMode) "แผนที่ตามหัวรถ" else "แผนที่ทิศเหนือ",
                            tint = if (headingUpMode) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(iconSize),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = ::handleRecenterClick,
                        modifier = Modifier.size(btnSize),
                    ) {
                        Icon(Icons.Default.CenterFocusStrong, contentDescription = "กลับตำแหน่งรถ", modifier = Modifier.size(iconSize))
                    }
                    if (activeParkingLat != null && activeParkingLng != null) {
                        FilledTonalIconButton(
                            onClick = { openExternalNavigation(activeParkingLat, activeParkingLng) },
                            modifier = Modifier.size(btnSize),
                        ) {
                            Icon(
                                Icons.Default.LocalParking,
                                contentDescription = "นำทางไปจุดจอด ${activeParkingLabel ?: ""}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(iconSize),
                            )
                        }
                    }
                    FilledTonalIconButton(
                        onClick = { openExternalNavigation(destLat ?: carLat, destLng ?: carLng) },
                        modifier = Modifier.size(btnSize),
                    ) {
                        Icon(Icons.Default.Map, contentDescription = "เปิด Google Maps", modifier = Modifier.size(iconSize))
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CockpitGpsStatusBannerPill(
    hasLocationPermission: Boolean,
    isLocationEnabled: Boolean,
    isDarkMap: Boolean,
    onRequestLocationPermission: () -> Unit,
    onOpenLocationSettings: () -> Unit,
) {
    val label = when {
        !hasLocationPermission -> "⚠ แตะขอสิทธิ์ GPS"
        !isLocationEnabled -> "⚠ เปิด GPS เครื่อง"
        else -> "กำลังหาสัญญาณ GPS..."
    }
    val bgColor = when {
        !hasLocationPermission -> Color(0xDC991B1B)
        !isLocationEnabled -> Color(0xDC92400E)
        isDarkMap -> Color(0xCC0F172A)
        else -> Color(0xE6FFFFFF)
    }
    val textColor = if (!hasLocationPermission || !isLocationEnabled || isDarkMap) {
        Color.White
    } else {
        Color(0xFF0F172A)
    }

    Surface(
        color = bgColor,
        border = BorderStroke(
            1.dp,
            if (!hasLocationPermission || !isLocationEnabled) Color.White.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
        ),
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.clickable(enabled = !hasLocationPermission || !isLocationEnabled) {
            if (!hasLocationPermission) onRequestLocationPermission()
            else if (!isLocationEnabled) onOpenLocationSettings()
        },
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun CockpitSlippyMapWebView(
    initialLat: Double,
    initialLng: Double,
    isDarkMap: Boolean,
    onWebViewReady: (WebView) -> Unit,
    onUserPanned: () -> Unit,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember(onUserPanned) {
        object {
            @JavascriptInterface
            fun onUserDrag() {
                mainHandler.post { onUserPanned() }
            }
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize().background(if (isDarkMap) Color(0xFF0B1120) else Color(0xFFDBE4EF)),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = "CarHub-Android/1.0"
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val uri = request?.url ?: return null
                        if (uri.host == "carhub.tiles" && uri.pathSegments.size >= 3) {
                            return fetchCockpitMapTile(
                                z = uri.pathSegments[0],
                                x = uri.pathSegments[1],
                                yPng = uri.pathSegments[2],
                                dark = isDarkMap,
                            )
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        onWebViewReady(this@apply)
                    }
                }
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    false
                }
                addJavascriptInterface(bridge, "CarHubCockpitMapBridge")
                loadDataWithBaseURL(
                    "https://carhub.local/",
                    buildCockpitMapHtml(initialLat, initialLng, isDarkMap),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        onRelease = { webView ->
            webView.removeJavascriptInterface("CarHubCockpitMapBridge")
            webView.destroy()
        },
    )
}

private fun fetchCockpitMapTile(z: String, x: String, yPng: String, dark: Boolean): WebResourceResponse? {
    val cacheKey = "$z/$x/$yPng"
    cockpitTileCache.get(cacheKey)?.let { cached ->
        return WebResourceResponse("image/png", null, ByteArrayInputStream(cached))
    }
    val urls = listOf(
        "https://tile.openstreetmap.org/$z/$x/$yPng",
        "https://a.tile.openstreetmap.fr/hot/$z/$x/$yPng",
    )
    for (url in urls) {
        val bytes = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CarHub-Android/1.0 (+https://github.com/pasitpattha-hue/CarHub)")
                .build()
            cockpitMapHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) {
            cockpitTileCache.put(cacheKey, bytes)
            return WebResourceResponse("image/png", null, ByteArrayInputStream(bytes))
        }
    }
    return null
}

private suspend fun searchCockpitPlacesNominatim(query: String): List<CockpitPlaceResult> =
    withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&limit=4&accept-language=th,en&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CarHub-Android/1.0")
                .build()
            cockpitMapHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val body = resp.body?.string().orEmpty()
                val arr = JSONArray(body)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val latVal = obj.optString("lat").toDoubleOrNull() ?: continue
                        val lonVal = obj.optString("lon").toDoubleOrNull() ?: continue
                        val nameVal = obj.optString("display_name")
                        if (nameVal.isNotBlank()) {
                            add(CockpitPlaceResult(nameVal, latVal, lonVal))
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

private fun buildCockpitMapHtml(initLat: Double, initLng: Double, isDarkMap: Boolean): String {
    val initialBodyClass = if (isDarkMap) "dark-map" else "light-map"
    return String.format(
        Locale.US,
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; user-select: none; -webkit-user-select: none; }
            html, body { width: 100vw; height: 100vh; overflow: hidden; touch-action: none; }
            body.dark-map, body.dark-map #map { background: #0b1120; }
            body.light-map, body.light-map #map { background: #e2e8f0; }
            #map { position: relative; width: 100vw; height: 100vh; overflow: hidden; }
            #mapRotator { position: absolute; left: 0; top: 0; transform-origin: 50%% 50%%; transition: transform 0.22s ease-out; will-change: transform; }
            body.dark-map #grid { position: absolute; inset: 0; background-image: linear-gradient(to right, rgba(56,189,248,0.10) 1px, transparent 1px), linear-gradient(to bottom, rgba(56,189,248,0.10) 1px, transparent 1px); background-size: 36px 36px; }
            body.light-map #grid { position: absolute; inset: 0; background-image: linear-gradient(to right, rgba(100,116,139,0.16) 1px, transparent 1px), linear-gradient(to bottom, rgba(100,116,139,0.16) 1px, transparent 1px); background-size: 36px 36px; }
            #tiles { position: absolute; inset: 0; overflow: hidden; }
            body.dark-map #tiles { filter: invert(0.92) hue-rotate(185deg) brightness(0.92) contrast(1.12) saturate(0.88); }
            body.light-map #tiles { filter: contrast(1.06) saturate(1.08); }
            .tile { position: absolute; width: 256px; height: 256px; pointer-events: none; }
            #overlay { position: absolute; inset: 0; pointer-events: none; z-index: 10; }
          </style>
        </head>
        <body class="$initialBodyClass">
          <div id="map">
            <div id="mapRotator">
              <div id="grid"></div>
              <div id="tiles"></div>
            </div>
            <svg id="overlay" width="100%%" height="100%%">
              <g id="parkPin" style="display:none">
                <circle cx="0" cy="0" r="13" fill="#0d9488" stroke="#ffffff" stroke-width="2.5"/>
                <text x="0" y="4" fill="#ffffff" font-family="sans-serif" font-size="12" font-weight="bold" text-anchor="middle">P</text>
              </g>
              <g id="destPin" style="display:none">
                <path d="M0,-26 C-8,-26 -13,-20 -13,-13 C-13,-5 0,0 0,0 C0,0 13,-5 13,-13 C13,-20 8,-26 0,-26 Z" fill="#ef4444" stroke="#ffffff" stroke-width="2"/>
                <circle cx="0" cy="-14" r="4.5" fill="#ffffff" />
              </g>
              <g id="carPin">
                <circle cx="0" cy="0" r="24" fill="rgba(16,185,129,0.22)" />
                <path d="M0,-20 L13,12 L0,5 L-13,12 Z" fill="#10b981" stroke="#ffffff" stroke-width="2.5" stroke-linejoin="round" />
              </g>
            </svg>
          </div>
          <script>
            (function() {
              var mapEl = document.getElementById('map');
              var rotatorEl = document.getElementById('mapRotator');
              var tilesEl = document.getElementById('tiles');
              var carPin = document.getElementById('carPin');
              var destPin = document.getElementById('destPin');
              var parkPin = document.getElementById('parkPin');

              var state = {
                viewLat: %.6f,
                viewLng: %.6f,
                carLat: %.6f,
                carLng: %.6f,
                destLat: null,
                destLng: null,
                parkLat: null,
                parkLng: null,
                zoom: 16,
                heading: 0,
                headingUp: true,
                followCar: true,
                renderedMapAngle: 0
              };

              function clampLat(lat) { return Math.max(-85.0511, Math.min(85.0511, lat)); }
              function wrapLng(lng) { return ((lng + 180) %% 360 + 360) %% 360 - 180; }

              function latLngToWorld(lat, lng, zoom) {
                var scale = 256 * Math.pow(2, zoom);
                var s = Math.sin(clampLat(lat) * Math.PI / 180);
                var x = (lng + 180) / 360 * scale;
                var y = (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * scale;
                return { x: x, y: y };
              }

              function worldToLatLng(px, py, zoom) {
                var scale = 256 * Math.pow(2, zoom);
                var lng = wrapLng(px / scale * 360 - 180);
                var n = Math.PI - 2 * Math.PI * py / scale;
                var lat = clampLat(180 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n))));
                return { lat: lat, lng: lng };
              }

              function activeAnchor(w, h) {
                return {
                  x: w / 2,
                  y: (state.headingUp && state.followCar) ? (h * 0.62) : (h / 2)
                };
              }

              function placePin(el, lat, lng, centerWorld, anchor, angleDeg, pinRotateDeg) {
                if (lat === null || lng === null) {
                  el.style.display = 'none';
                  return;
                }
                el.style.display = 'block';
                var pt = latLngToWorld(lat, lng, state.zoom);
                var dx = pt.x - centerWorld.x;
                var dy = pt.y - centerWorld.y;
                var rad = angleDeg * Math.PI / 180;
                var cosR = Math.cos(rad);
                var sinR = Math.sin(rad);
                var sx = anchor.x + (dx * cosR - dy * sinR);
                var sy = anchor.y + (dx * sinR + dy * cosR);
                el.setAttribute('transform', 'translate(' + sx + ',' + sy + ') rotate(' + pinRotateDeg + ')');
              }

              function render() {
                var w = mapEl.clientWidth || 400;
                var h = mapEl.clientHeight || 300;
                var anchor = activeAnchor(w, h);
                var targetMapAngle = state.headingUp ? -state.heading : 0;
                var diff = ((targetMapAngle - state.renderedMapAngle) %% 360 + 540) %% 360 - 180;
                state.renderedMapAngle += diff;

                var rotSize = Math.ceil(Math.hypot(w, h)) + 512;
                rotatorEl.style.width = rotSize + 'px';
                rotatorEl.style.height = rotSize + 'px';
                rotatorEl.style.left = Math.round(anchor.x - rotSize / 2) + 'px';
                rotatorEl.style.top = Math.round(anchor.y - rotSize / 2) + 'px';
                rotatorEl.style.transform = 'rotate(' + state.renderedMapAngle.toFixed(1) + 'deg)';

                var centerWorld = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                var topLeftX = centerWorld.x - rotSize / 2;
                var topLeftY = centerWorld.y - rotSize / 2;
                var maxTiles = Math.pow(2, state.zoom);

                var startCol = Math.floor(topLeftX / 256);
                var endCol = Math.floor((topLeftX + rotSize) / 256);
                var startRow = Math.floor(topLeftY / 256);
                var endRow = Math.floor((topLeftY + rotSize) / 256);

                tilesEl.innerHTML = '';
                for (var col = startCol; col <= endCol; col++) {
                  for (var row = startRow; row <= endRow; row++) {
                    if (row < 0 || row >= maxTiles) continue;
                    var wrappedCol = ((col %% maxTiles) + maxTiles) %% maxTiles;
                    var img = document.createElement('img');
                    img.className = 'tile';
                    img.style.left = Math.round(col * 256 - topLeftX) + 'px';
                    img.style.top = Math.round(row * 256 - topLeftY) + 'px';
                    img.src = 'https://carhub.tiles/' + state.zoom + '/' + wrappedCol + '/' + row + '.png';
                    img.onerror = function() { this.style.display = 'none'; };
                    tilesEl.appendChild(img);
                  }
                }

                var carPinAngle = state.headingUp ? 0 : state.heading;
                placePin(parkPin, state.parkLat, state.parkLng, centerWorld, anchor, state.renderedMapAngle, 0);
                placePin(destPin, state.destLat, state.destLng, centerWorld, anchor, state.renderedMapAngle, 0);
                placePin(carPin, state.carLat, state.carLng, centerWorld, anchor, state.renderedMapAngle, carPinAngle);
              }

              window.updateCockpitMap = function(carLat, carLng, destLat, destLng, parkLat, parkLng, followCar, headingDeg, headingUp) {
                state.carLat = carLat;
                state.carLng = carLng;
                state.destLat = destLat;
                state.destLng = destLng;
                state.parkLat = parkLat;
                state.parkLng = parkLng;
                state.followCar = !!followCar;
                if (typeof headingDeg === 'number' && isFinite(headingDeg)) {
                  state.heading = headingDeg;
                }
                if (typeof headingUp === 'boolean') {
                  state.headingUp = headingUp;
                }
                if (followCar) {
                  state.viewLat = carLat;
                  state.viewLng = carLng;
                }
                render();
              };

              window.focusCockpitPoint = function(lat, lng) {
                state.viewLat = lat;
                state.viewLng = lng;
                render();
              };

              window.cockpitZoom = function(delta) {
                state.zoom = Math.max(4, Math.min(19, state.zoom + delta));
                render();
              };

              window.setCockpitMapTheme = function(isDark) {
                document.body.className = isDark ? 'dark-map' : 'light-map';
              };

              var dragging = false;
              var startX = 0, startY = 0;
              var startCenterWorld = null;

              mapEl.addEventListener('pointerdown', function(e) {
                dragging = true;
                startX = e.clientX;
                startY = e.clientY;
                startCenterWorld = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
              });

              window.addEventListener('pointermove', function(e) {
                if (!dragging || !startCenterWorld) return;
                var dx = e.clientX - startX;
                var dy = e.clientY - startY;
                if (Math.abs(dx) > 6 || Math.abs(dy) > 6) {
                  state.followCar = false;
                  if (window.CarHubCockpitMapBridge) window.CarHubCockpitMapBridge.onUserDrag();
                  var rad = state.renderedMapAngle * Math.PI / 180;
                  var cosR = Math.cos(rad);
                  var sinR = Math.sin(rad);
                  var worldDx = dx * cosR + dy * sinR;
                  var worldDy = -dx * sinR + dy * cosR;
                  var nextLatLng = worldToLatLng(startCenterWorld.x - worldDx, startCenterWorld.y - worldDy, state.zoom);
                  state.viewLat = nextLatLng.lat;
                  state.viewLng = nextLatLng.lng;
                  render();
                }
              });

              window.addEventListener('pointerup', function() { dragging = false; });
              window.addEventListener('resize', render);
              render();
            })();
          </script>
        </body>
        </html>
        """.trimIndent(),
        initLat,
        initLng,
        initLat,
        initLng,
    )
}
