package com.carhub.app.ui.components

import android.annotation.SuppressLint
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Card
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.location.LocationListenerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.domain.OsmRoadContributorEngine
import com.carhub.app.domain.OsrmNavigationEngine
import com.carhub.app.domain.PlaceCandidate
import com.carhub.app.service.CarHubNavigator
import com.carhub.app.service.NavStatus
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

/**
 * Full-height right-pane live GPS map card for the RHD Android Auto Coolwalk Cockpit
 * with 100% in-app OSRM navigation, frequent places picker, and long-press pin creation.
 * Zero API key required (OpenStreetMap tiles + OSRM public router).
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
    @Suppress("UNUSED_PARAMETER") onSwitchToAnalytics: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") minimalOverlay: Boolean = true,
    hasLocationPermission: Boolean = true,
    isLocationEnabled: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    onOpenLocationSettings: () -> Unit = {},
    onStandbySpeedChange: ((Double) -> Unit)? = null,
    frequentPlaces: List<Pair<GeofenceEntity, Int>> = emptyList(),
    placeCandidates: List<PlaceCandidate> = emptyList(),
    onSaveFrequentPlace: (PlaceDraft) -> String = { "" },
    onDeleteFrequentPlace: (String) -> Unit = {},
    onMarkPlaceOsmSubmitted: (String) -> Unit = {},
    onDismissPlaceCandidate: (String) -> Unit = {},
    savedGeofences: List<GeofenceEntity> = emptyList(),
    parkingLogs: List<ParkingLogEntity> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDarkMap = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val navState by CarHubNavigator.state.collectAsStateWithLifecycle()

    var carLat by remember { mutableDoubleStateOf(liveLat ?: activeParkingLat ?: 13.7563) }
    var carLng by remember { mutableDoubleStateOf(liveLng ?: activeParkingLng ?: 100.5018) }
    var carHeadingDeg by remember { mutableFloatStateOf(liveHeadingDeg ?: 0f) }
    var headingUpMode by rememberSaveable { mutableStateOf(true) }
    var hasRealGpsFix by remember {
        mutableStateOf(liveLat != null && liveLng != null && isValidCoordinate(liveLat, liveLng))
    }
    var followCar by remember { mutableStateOf(true) }
    var mapWebViewRef by remember { mutableStateOf<WebView?>(null) }

    var showDestinationsSheet by remember { mutableStateOf(false) }
    var editingPlaceDraft by remember { mutableStateOf<PlaceDraft?>(null) }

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

    // Forward latest GPS fix into the shared OSRM navigator
    LaunchedEffect(carLat, carLng, hasRealGpsFix) {
        if (hasRealGpsFix) {
            CarHubNavigator.updatePosition(carLat, carLng)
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
        navState.destLat,
        navState.destLng,
        activeParkingLat,
        activeParkingLng,
        followCar,
        mapWebViewRef,
    ) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val dLatStr = navState.destLat?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
        val dLngStr = navState.destLng?.let { String.format(Locale.US, "%.6f", it) } ?: "null"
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

    // Push OSRM route polyline only when routeVersion changes
    LaunchedEffect(navState.routeVersion, mapWebViewRef) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val pts = navState.route?.points.orEmpty()
        val arr = JSONArray()
        pts.forEach { pt ->
            arr.put(JSONArray().put(pt.lat).put(pt.lng))
        }
        webView.evaluateJavascript("if (window.setCockpitRoute) window.setCockpitRoute($arr);", null)
    }

    LaunchedEffect(isDarkMap, mapWebViewRef) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val jsTheme = if (isDarkMap) "true" else "false"
        webView.evaluateJavascript("if (window.setCockpitMapTheme) window.setCockpitMapTheme($jsTheme);", null)
    }

    fun startInAppNavigation(destLat: Double, destLng: Double, label: String) {
        followCar = true
        showDestinationsSheet = false
        editingPlaceDraft = null
        CarHubNavigator.start(
            context = context,
            destLat = destLat,
            destLng = destLng,
            label = label,
            fromLat = if (hasRealGpsFix) carLat else null,
            fromLng = if (hasRealGpsFix) carLng else null,
        )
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
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompactOverlay = maxHeight < 280.dp || maxWidth < 360.dp

            CockpitSlippyMapWebView(
                initialLat = carLat,
                initialLng = carLng,
                isDarkMap = isDarkMap,
                onWebViewReady = { mapWebViewRef = it },
                onUserPanned = { followCar = false },
                onLongPress = { lat, lng ->
                    editingPlaceDraft = PlaceDraft(null, "", lat, lng)
                },
            )

            // Top overlay: Active OSRM Navigation Banner OR compact Speed Pill + GPS warning
            if (navState.status != NavStatus.IDLE) {
                val progress = navState.progress
                val primaryText = when (navState.status) {
                    NavStatus.ACTIVE -> if (progress != null) {
                        "${OsrmNavigationEngine.thaiInstruction(progress.nextStep)} (${OsrmNavigationEngine.formatDistanceTh(progress.distanceToNextStepM)})"
                    } else {
                        navState.destLabel
                    }
                    else -> navState.message ?: navState.destLabel
                }
                val subText = if (navState.status == NavStatus.ACTIVE && progress != null) {
                    val eta = OsrmNavigationEngine.formatEta(progress.remainingS, System.currentTimeMillis())
                    "${OsrmNavigationEngine.formatDistanceTh(progress.remainingM)} • ${OsrmNavigationEngine.formatDurationTh(progress.remainingS)} • ถึง $eta • ${navState.destLabel}"
                } else {
                    navState.destLabel
                }
                val bannerBg = when (navState.status) {
                    NavStatus.ARRIVED -> Color(0xE614532D)
                    NavStatus.ERROR -> Color(0xE67F1D1D)
                    else -> Color(0xE60F172A)
                }
                Surface(
                    color = bannerBg,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Navigation,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = primaryText,
                                color = Color.White,
                                fontSize = if (isCompactOverlay) 12.sp else 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subText.isNotBlank()) {
                                Text(
                                    text = subText,
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(
                            onClick = { CarHubNavigator.stop() },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "หยุดนำทาง", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else {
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
            }

            // Bottom-Left: "ไปไหนดี" destinations & frequent places trigger
            val candidateCount = placeCandidates.size
            Surface(
                color = if (isDarkMap) Color(0xE60F172A) else Color(0xF2FFFFFF),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .heightIn(min = 38.dp)
                    .clickable { showDestinationsSheet = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (candidateCount > 0) "ไปไหนดี ($candidateCount)" else "ไปไหนดี",
                        color = if (isDarkMap) Color.White else Color(0xFF0F172A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }

            // Bottom-Right: Park Nav (if spot exists) + Heading-Up toggle + Recenter
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeParkingLat != null && activeParkingLng != null && !navState.isNavigating) {
                    FilledTonalIconButton(
                        onClick = {
                            startInAppNavigation(
                                activeParkingLat,
                                activeParkingLng,
                                activeParkingLabel?.ifBlank { null } ?: "จุดจอดรถ",
                            )
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocalParking,
                            contentDescription = "นำทางไปจุดจอด",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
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
        }
    }

    if (showDestinationsSheet) {
        DestinationsSheet(
            carLat = if (hasRealGpsFix) carLat else null,
            carLng = if (hasRealGpsFix) carLng else null,
            frequentPlaces = frequentPlaces,
            placeCandidates = placeCandidates,
            parkingLat = activeParkingLat,
            parkingLng = activeParkingLng,
            parkingLabel = activeParkingLabel,
            onNavigate = ::startInAppNavigation,
            onEditPlace = { draft ->
                showDestinationsSheet = false
                editingPlaceDraft = draft
            },
            onDismissCandidate = onDismissPlaceCandidate,
            onDismiss = { showDestinationsSheet = false },
            savedGeofences = savedGeofences,
            parkingLogs = parkingLogs,
        )
    }

    editingPlaceDraft?.let { draft ->
        FrequentPlaceEditDialog(
            draft = draft,
            onSave = onSaveFrequentPlace,
            onDelete = if (draft.existingId != null) onDeleteFrequentPlace else null,
            onContributeOsm = { id, savedDraft ->
                onMarkPlaceOsmSubmitted(id)
                val tags = OsmRoadContributorEngine.buildPlaceOsmTags(
                    name = savedDraft.name,
                    categoryKey = savedDraft.categoryKey,
                    note = savedDraft.note,
                )
                OsmRoadContributorEngine.openOsmEditorForPlace(context, savedDraft.lat, savedDraft.lng, tags)
                editingPlaceDraft = null
            },
            onNavigate = { target ->
                startInAppNavigation(target.lat, target.lng, target.name.ifBlank { "จุดหมาย" })
            },
            onDismiss = { editingPlaceDraft = null },
        )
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
    onLongPress: (Double, Double) -> Unit,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember(onUserPanned, onLongPress) {
        object {
            @JavascriptInterface
            fun onUserDrag() {
                mainHandler.post { onUserPanned() }
            }

            @JavascriptInterface
            fun onMapLongPress(lat: Double, lng: Double) {
                if (isValidCoordinate(lat, lng)) {
                    mainHandler.post { onLongPress(lat, lng) }
                }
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
                settings.userAgentString = "CarHub-Android/1.5"
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val uri = request?.url ?: return null
                        if (uri.host == "carhub.tiles" && uri.pathSegments.size >= 3) {
                            return CarHubMapTileClient.fetchTileResponse(
                                context = ctx,
                                z = uri.pathSegments[0],
                                x = uri.pathSegments[1],
                                yPng = uri.pathSegments[2],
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
              <polyline id="routeLine" fill="none" stroke="#38bdf8" stroke-width="6" stroke-linecap="round" stroke-linejoin="round" stroke-opacity="0.92" />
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
              var routeLine = document.getElementById('routeLine');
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
                routePoints: [],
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

                if (routeLine) {
                  if (state.routePoints && state.routePoints.length >= 2) {
                    var rad = state.renderedMapAngle * Math.PI / 180;
                    var cosR = Math.cos(rad);
                    var sinR = Math.sin(rad);
                    var ptsStr = [];
                    for (var i = 0; i < state.routePoints.length; i++) {
                      var rp = state.routePoints[i];
                      var rpt = latLngToWorld(rp[0], rp[1], state.zoom);
                      var rdx = rpt.x - centerWorld.x;
                      var rdy = rpt.y - centerWorld.y;
                      var rsx = anchor.x + (rdx * cosR - rdy * sinR);
                      var rsy = anchor.y + (rdx * sinR + rdy * cosR);
                      ptsStr.push(rsx.toFixed(1) + ',' + rsy.toFixed(1));
                    }
                    routeLine.setAttribute('points', ptsStr.join(' '));
                  } else {
                    routeLine.setAttribute('points', '');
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

              window.setCockpitRoute = function(pts) {
                state.routePoints = Array.isArray(pts) ? pts : [];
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
              var lpTimer = null;
              var lpMoved = false;

              function clearLp() {
                if (lpTimer) { clearTimeout(lpTimer); lpTimer = null; }
              }

              mapEl.addEventListener('pointerdown', function(e) {
                dragging = true;
                startX = e.clientX;
                startY = e.clientY;
                lpMoved = false;
                startCenterWorld = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                clearLp();
                lpTimer = setTimeout(function() {
                  if (lpMoved || !dragging) return;
                  dragging = false;
                  var rect = mapEl.getBoundingClientRect();
                  var w = mapEl.clientWidth || 400;
                  var h = mapEl.clientHeight || 300;
                  var anchor = activeAnchor(w, h);
                  var sx = startX - rect.left - anchor.x;
                  var sy = startY - rect.top - anchor.y;
                  var rad = state.renderedMapAngle * Math.PI / 180;
                  var cosR = Math.cos(rad);
                  var sinR = Math.sin(rad);
                  var worldDx = sx * cosR + sy * sinR;
                  var worldDy = -sx * sinR + sy * cosR;
                  var cWorld = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                  var tapped = worldToLatLng(cWorld.x + worldDx, cWorld.y + worldDy, state.zoom);
                  if (window.CarHubCockpitMapBridge && window.CarHubCockpitMapBridge.onMapLongPress) {
                    window.CarHubCockpitMapBridge.onMapLongPress(tapped.lat, tapped.lng);
                  }
                }, 600);
              });

              window.addEventListener('pointermove', function(e) {
                if (!dragging || !startCenterWorld) return;
                var dx = e.clientX - startX;
                var dy = e.clientY - startY;
                if (Math.abs(dx) > 6 || Math.abs(dy) > 6) {
                  lpMoved = true;
                  clearLp();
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

              window.addEventListener('pointerup', function() { dragging = false; clearLp(); });
              window.addEventListener('pointercancel', function() { dragging = false; clearLp(); });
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
