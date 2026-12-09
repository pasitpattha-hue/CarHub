package com.carhub.app.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs

private data class NominatimPlaceResult(
    val displayName: String,
    val lat: Double,
    val lng: Double,
)

private val mapHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

@Composable
fun GeofenceMapPickerDialog(
    initialGeofence: GeofenceEntity?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        type: GeofenceLabelType,
        lat: Double,
        lng: Double,
        radiusMeters: Double,
        suppressAlert: Boolean,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var type by remember(initialGeofence) {
        mutableStateOf(initialGeofence?.labelType ?: GeofenceLabelType.HOME)
    }
    var name by remember(initialGeofence) {
        mutableStateOf(initialGeofence?.name ?: "บ้าน")
    }
    var lat by remember(initialGeofence) {
        mutableDoubleStateOf(initialGeofence?.lat ?: 13.7563)
    }
    var lng by remember(initialGeofence) {
        mutableDoubleStateOf(initialGeofence?.lng ?: 100.5018)
    }
    var radiusMeters by remember(initialGeofence) {
        mutableFloatStateOf((initialGeofence?.radiusMeters?.toFloat() ?: 150f).coerceIn(50f, 1000f))
    }
    var suppressAlert by remember(initialGeofence) {
        mutableStateOf(initialGeofence?.suppressParkingNotification ?: true)
    }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<NominatimPlaceResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var isLocatingGps by remember { mutableStateOf(false) }
    var locationNotice by remember { mutableStateOf<String?>(null) }

    var showManualCoords by remember { mutableStateOf(false) }
    var manualLatText by remember { mutableStateOf(String.format(Locale.US, "%.5f", lat)) }
    var manualLngText by remember { mutableStateOf(String.format(Locale.US, "%.5f", lng)) }

    LaunchedEffect(lat, lng) {
        if (manualLatText.toDoubleOrNull()?.let { abs(it - lat) > 1e-6 } != false) {
            manualLatText = String.format(Locale.US, "%.5f", lat)
        }
        if (manualLngText.toDoubleOrNull()?.let { abs(it - lng) > 1e-6 } != false) {
            manualLngText = String.format(Locale.US, "%.5f", lng)
        }
    }

    var recenterSignal by remember { mutableIntStateOf(0) }
    var mapWebViewRef by remember { mutableStateOf<WebView?>(null) }

    fun fetchCurrentLocation() {
        isLocatingGps = true
        locationNotice = null
        scope.launch {
            val loc = resolveCurrentLocation(context)
            isLocatingGps = false
            if (loc != null) {
                lat = loc.latitude
                lng = loc.longitude
                recenterSignal++
                locationNotice = "ใช้พิกัด GPS ปัจจุบันแล้ว"
            } else {
                locationNotice = "ไม่พบสัญญาณ GPS กรุณาเปิด Location หรือแตะเลือกบนแผนที่"
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchCurrentLocation()
        } else {
            locationNotice = "กรุณาอนุญาตสิทธิ์ตำแหน่งเพื่อปักหมุด GPS ปัจจุบัน"
        }
    }

    fun triggerSearch() {
        val q = searchQuery.trim()
        if (q.isBlank()) return
        isSearching = true
        locationNotice = null
        scope.launch {
            val found = searchPlacesNominatim(q)
            isSearching = false
            searchResults = found
            if (found.isEmpty()) {
                locationNotice = "ไม่พบสถานที่ \"$q\" ลองคำสั้นลงหรือแตะบนแผนที่"
            }
        }
    }

    LaunchedEffect(lat, lng, radiusMeters, recenterSignal, mapWebViewRef) {
        val webView = mapWebViewRef ?: return@LaunchedEffect
        val shouldRecenter = recenterSignal > 0
        webView.evaluateJavascript(
            String.format(
                Locale.US,
                "if (window.updateMapState) window.updateMapState(%.6f, %.6f, %.1f, %s);",
                lat,
                lng,
                radiusMeters.toDouble(),
                if (shouldRecenter) "true" else "false",
            ),
            null,
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp)
                .padding(vertical = 8.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (initialGeofence == null) "เพิ่ม Geofence บนแผนที่" else "แก้ไข Geofence",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GeofenceLabelType.entries.forEach { t ->
                            val defaultLabel = when (t) {
                                GeofenceLabelType.HOME -> "บ้าน"
                                GeofenceLabelType.WORK -> "ออฟฟิศ"
                                GeofenceLabelType.CUSTOM -> "จุดสำคัญ"
                            }
                            FilterChip(
                                selected = type == t,
                                onClick = {
                                    val prevDefault = when (type) {
                                        GeofenceLabelType.HOME -> "บ้าน"
                                        GeofenceLabelType.WORK -> "ออฟฟิศ"
                                        GeofenceLabelType.CUSTOM -> "จุดสำคัญ"
                                    }
                                    if (name.isBlank() || name == prevDefault || name == type.name) {
                                        name = defaultLabel
                                    }
                                    type = t
                                },
                                label = { Text(t.name) },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("ชื่อพื้นที่ (เช่น บ้าน, ออฟฟิศ)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("ค้นหาสถานที่บนแผนที่...") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                            trailingIcon = {
                                if (isSearching) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(onClick = { triggerSearch() }) {
                                        Icon(Icons.Default.Search, contentDescription = "Search place")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val hasFine = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                ) == PackageManager.PERMISSION_GRANTED
                                val hasCoarse = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasFine || hasCoarse) {
                                    fetchCurrentLocation()
                                } else {
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        )
                                    )
                                }
                            },
                        ) {
                            if (isLocatingGps) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("GPS")
                        }
                    }

                    if (searchResults.isNotEmpty()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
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
                                                lat = place.lat
                                                lng = place.lng
                                                recenterSignal++
                                                if (name.isBlank() || name == "จุดสำคัญ") {
                                                    name = place.displayName.substringBefore(",").trim().take(36)
                                                }
                                                searchResults = emptyList()
                                                locationNotice = null
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    locationNotice?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                            .clip(RoundedCornerShape(14.dp)),
                    ) {
                        OsmMapWebView(
                            initialLat = lat,
                            initialLng = lng,
                            initialRadiusMeters = radiusMeters.toDouble(),
                            onWebViewReady = { webView -> mapWebViewRef = webView },
                            onPinMoved = { pickedLat, pickedLng ->
                                lat = pickedLat
                                lng = pickedLng
                                locationNotice = null
                            },
                        )

                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalIconButton(
                                onClick = { mapWebViewRef?.evaluateJavascript("window.mapZoom && window.mapZoom(1);", null) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Zoom in", modifier = Modifier.size(18.dp))
                            }
                            FilledTonalIconButton(
                                onClick = { mapWebViewRef?.evaluateJavascript("window.mapZoom && window.mapZoom(-1);", null) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Zoom out", modifier = Modifier.size(18.dp))
                            }
                            FilledTonalIconButton(
                                onClick = { mapWebViewRef?.evaluateJavascript("window.mapRecenter && window.mapRecenter();", null) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Center pin", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "รัศมีพื้นที่: ${radiusMeters.toInt()} เมตร",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "แตะแผนที่เพื่อปักหมุด",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Slider(
                            value = radiusMeters,
                            onValueChange = { raw ->
                                radiusMeters = ((raw / 25f).toInt() * 25f).coerceIn(50f, 1000f)
                            },
                            valueRange = 50f..1000f,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ซ่อนแจ้งเตือนจอดรถเมื่ออยู่ในพื้นที่นี้",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = suppressAlert, onCheckedChange = { suppressAlert = it })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format(Locale.US, "พิกัด: %.5f, %.5f", lat, lng),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { showManualCoords = !showManualCoords }) {
                            Text(if (showManualCoords) "ซ่อนพิกัด" else "กรอกพิกัดเอง")
                        }
                    }

                    if (showManualCoords) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = manualLatText,
                                onValueChange = { txt ->
                                    manualLatText = txt
                                    txt.toDoubleOrNull()?.takeIf { it in -85.0..85.0 }?.let {
                                        lat = it
                                        recenterSignal++
                                    }
                                },
                                label = { Text("Lat") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = manualLngText,
                                onValueChange = { txt ->
                                    manualLngText = txt
                                    txt.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }?.let {
                                        lng = it
                                        recenterSignal++
                                    }
                                },
                                label = { Text("Lng") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("ยกเลิก")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val cleanName = name.trim().ifBlank { type.name }
                            onSave(cleanName, type, lat, lng, radiusMeters.toDouble(), suppressAlert)
                        },
                    ) {
                        Text("บันทึก Geofence")
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun OsmMapWebView(
    initialLat: Double,
    initialLng: Double,
    initialRadiusMeters: Double,
    onWebViewReady: (WebView) -> Unit,
    onPinMoved: (Double, Double) -> Unit,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember(onPinMoved) {
        object {
            @JavascriptInterface
            fun onLocationPicked(pickedLat: Double, pickedLng: Double) {
                mainHandler.post { onPinMoved(pickedLat, pickedLng) }
            }
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = "CarHub-Android/1.0"
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                        consoleMessage?.let {
                            Log.d("CarHubMapJS", "${it.messageLevel()}: ${it.message()}")
                        }
                        return super.onConsoleMessage(consoleMessage)
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val uri = request?.url ?: return null
                        if (uri.host == "tile.openstreetmap.org" && uri.pathSegments.size >= 3) {
                            return fetchMapTileResponse(uri.pathSegments[0], uri.pathSegments[1], uri.pathSegments[2])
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
                addJavascriptInterface(bridge, "CarHubMapBridge")
                loadDataWithBaseURL(
                    "https://carhub.local/",
                    buildSlippyMapHtml(initialLat, initialLng, initialRadiusMeters),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        onRelease = { webView ->
            webView.removeJavascriptInterface("CarHubMapBridge")
            webView.destroy()
        },
    )
}

private fun fetchMapTileResponse(z: String, x: String, yPng: String): WebResourceResponse? {
    val urls = listOf(
        "https://tile.openstreetmap.org/$z/$x/$yPng",
        "https://basemaps.cartocdn.com/rastertiles/voyager/$z/$x/$yPng",
    )
    for (url in urls) {
        val bytes = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CarHub-Android/1.0 (https://github.com/pasitpattha-hue/CarHub)")
                .build()
            mapHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) {
            return WebResourceResponse("image/png", null, ByteArrayInputStream(bytes))
        }
    }
    return null
}

@SuppressLint("MissingPermission")
private suspend fun resolveCurrentLocation(context: Context): Location? {
    val fineGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val coarseGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    if (!fineGranted && !coarseGranted) return null

    val fused = suspendCancellableCoroutine<Location?> { cont ->
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        cont.invokeOnCancellation { cts.cancel() }
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    if (cont.isActive) cont.resume(loc)
                } else {
                    client.lastLocation
                        .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }
            }
            .addOnFailureListener {
                client.lastLocation
                    .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
    }
    if (fused != null) return fused

    return runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@runCatching null
        lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
    }.getOrNull()
}

private suspend fun searchPlacesNominatim(query: String): List<NominatimPlaceResult> =
    withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&limit=5&accept-language=th,en&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CarHub-Android/1.0")
                .build()
            mapHttpClient.newCall(req).execute().use { resp ->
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
                            add(NominatimPlaceResult(nameVal, latVal, lonVal))
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

private fun buildSlippyMapHtml(initLat: Double, initLng: Double, initRadiusMeters: Double): String {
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
            html, body { width: 100vw; height: 100vh; overflow: hidden; background: #dbe4ef; font-family: sans-serif; touch-action: none; }
            #map { position: relative; width: 100vw; height: 100vh; overflow: hidden; background: #dbe4ef; }
            #tiles { position: absolute; left: 0; top: 0; width: 100%%; height: 100%%; overflow: hidden; }
            .tile { position: absolute; width: 256px; height: 256px; pointer-events: none; }
            #grid { position: absolute; left: 0; top: 0; width: 100%%; height: 100%%; background-image: linear-gradient(to right, rgba(100,116,139,0.14) 1px, transparent 1px), linear-gradient(to bottom, rgba(100,116,139,0.14) 1px, transparent 1px); background-size: 32px 32px; display: none; }
            #offlineBanner { position: absolute; top: 8px; left: 8px; background: rgba(15,23,42,0.78); color: #fff; font-size: 11px; padding: 4px 8px; border-radius: 6px; display: none; z-index: 20; }
            #overlay { position: absolute; left: 0; top: 0; width: 100%%; height: 100%%; pointer-events: none; z-index: 10; display: block; }
            .attrib { position: absolute; left: 8px; bottom: 6px; background: rgba(255,255,255,0.82); font-size: 10px; color: #334155; padding: 2px 6px; border-radius: 4px; z-index: 20; pointer-events: none; }
          </style>
        </head>
        <body>
          <div id="map">
            <div id="grid"></div>
            <div id="tiles"></div>
            <svg id="overlay" width="100%%" height="100%%">
              <circle id="radiusCircle" cx="0" cy="0" r="30" fill="rgba(37,99,235,0.20)" stroke="#2563eb" stroke-width="2" />
              <g id="pinGroup" transform="translate(0,0)">
                <circle cx="0" cy="0" r="14" fill="rgba(220,38,38,0.22)" />
                <path d="M0,-26 C-8,-26 -13,-20 -13,-13 C-13,-5 0,0 0,0 C0,0 13,-5 13,-13 C13,-20 8,-26 0,-26 Z" fill="#dc2626" stroke="#ffffff" stroke-width="2"/>
                <circle cx="0" cy="-14" r="4.5" fill="#ffffff" />
              </g>
            </svg>
            <div id="offlineBanner">โหมดแผนที่ออฟไลน์ — แตะเพื่อเลือกหรือใช้ปุ่ม GPS</div>
            <div class="attrib">© OpenStreetMap</div>
          </div>
          <script>
            (function() {
              var mapEl = document.getElementById('map');
              var tilesEl = document.getElementById('tiles');
              var gridEl = document.getElementById('grid');
              var offlineBanner = document.getElementById('offlineBanner');
              var circleEl = document.getElementById('radiusCircle');
              var pinEl = document.getElementById('pinGroup');

              var state = {
                viewLat: %.6f,
                viewLng: %.6f,
                pinLat: %.6f,
                pinLng: %.6f,
                radiusMeters: %.1f,
                zoom: 16
              };
              var tileFailedCount = 0;
              var tileLoadedCount = 0;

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
                var lng = wrapLng((px / scale) * 360 - 180);
                var n = Math.PI - 2 * Math.PI * (py / scale);
                var lat = clampLat(180 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n))));
                return { lat: lat, lng: lng };
              }

              function render() {
                var w = mapEl.clientWidth || window.innerWidth || 320;
                var h = mapEl.clientHeight || window.innerHeight || 230;
                var center = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                var topLeftX = center.x - w / 2;
                var topLeftY = center.y - h / 2;

                var startTx = Math.floor(topLeftX / 256);
                var endTx = Math.floor((topLeftX + w) / 256);
                var startTy = Math.floor(topLeftY / 256);
                var endTy = Math.floor((topLeftY + h) / 256);
                var numTiles = Math.pow(2, state.zoom);

                tilesEl.innerHTML = '';
                for (var tx = startTx; tx <= endTx; tx++) {
                  for (var ty = startTy; ty <= endTy; ty++) {
                    if (ty < 0 || ty >= numTiles) continue;
                    var wrappedTx = ((tx %% numTiles) + numTiles) %% numTiles;
                    var img = document.createElement('img');
                    img.className = 'tile';
                    img.style.left = Math.round(tx * 256 - topLeftX) + 'px';
                    img.style.top = Math.round(ty * 256 - topLeftY) + 'px';
                    img.src = 'https://tile.openstreetmap.org/' + state.zoom + '/' + wrappedTx + '/' + ty + '.png';
                    img.onload = function() {
                      tileLoadedCount++;
                      gridEl.style.display = 'none';
                      offlineBanner.style.display = 'none';
                    };
                    img.onerror = function() {
                      tileFailedCount++;
                      if (tileLoadedCount === 0 && tileFailedCount >= 2) {
                        gridEl.style.display = 'block';
                        offlineBanner.style.display = 'block';
                      }
                    };
                    tilesEl.appendChild(img);
                  }
                }

                var pinWorld = latLngToWorld(state.pinLat, state.pinLng, state.zoom);
                var pinSx = pinWorld.x - topLeftX;
                var pinSy = pinWorld.y - topLeftY;
                var mPerPx = 156543.03392 * Math.cos(state.pinLat * Math.PI / 180) / Math.pow(2, state.zoom);
                var rPx = Math.max(8, state.radiusMeters / Math.max(0.01, mPerPx));

                circleEl.setAttribute('cx', pinSx.toFixed(1));
                circleEl.setAttribute('cy', pinSy.toFixed(1));
                circleEl.setAttribute('r', rPx.toFixed(1));
                pinEl.setAttribute('transform', 'translate(' + pinSx.toFixed(1) + ',' + pinSy.toFixed(1) + ')');
              }

              var dragging = false;
              var movedDist = 0;
              var downX = 0, downY = 0;
              var startCenterWorld = null;

              mapEl.addEventListener('pointerdown', function(e) {
                dragging = true;
                movedDist = 0;
                downX = e.clientX;
                downY = e.clientY;
                startCenterWorld = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                if (mapEl.setPointerCapture) mapEl.setPointerCapture(e.pointerId);
              });

              mapEl.addEventListener('pointermove', function(e) {
                if (!dragging || !startCenterWorld) return;
                var dx = e.clientX - downX;
                var dy = e.clientY - downY;
                movedDist = Math.max(movedDist, Math.hypot(dx, dy));
                if (movedDist > 4) {
                  var nextCenter = worldToLatLng(startCenterWorld.x - dx, startCenterWorld.y - dy, state.zoom);
                  state.viewLat = nextCenter.lat;
                  state.viewLng = nextCenter.lng;
                  render();
                }
              });

              function finishPointer(e) {
                if (!dragging) return;
                dragging = false;
                if (movedDist < 8) {
                  var rect = mapEl.getBoundingClientRect();
                  var sx = e.clientX - rect.left;
                  var sy = e.clientY - rect.top;
                  var w = mapEl.clientWidth || window.innerWidth || 320;
                  var h = mapEl.clientHeight || window.innerHeight || 230;
                  var center = latLngToWorld(state.viewLat, state.viewLng, state.zoom);
                  var picked = worldToLatLng(center.x - w / 2 + sx, center.y - h / 2 + sy, state.zoom);
                  state.pinLat = picked.lat;
                  state.pinLng = picked.lng;
                  render();
                  if (window.CarHubMapBridge && window.CarHubMapBridge.onLocationPicked) {
                    window.CarHubMapBridge.onLocationPicked(picked.lat, picked.lng);
                  }
                }
              }

              mapEl.addEventListener('pointerup', finishPointer);
              mapEl.addEventListener('pointercancel', function() { dragging = false; });

              window.mapZoom = function(delta) {
                var next = state.zoom + delta;
                if (next >= 5 && next <= 19) {
                  state.zoom = next;
                  render();
                }
              };
              window.mapRecenter = function() {
                state.viewLat = state.pinLat;
                state.viewLng = state.pinLng;
                render();
              };
              window.updateMapState = function(newLat, newLng, newRadius, recenter) {
                state.pinLat = newLat;
                state.pinLng = newLng;
                state.radiusMeters = newRadius;
                if (recenter) {
                  state.viewLat = newLat;
                  state.viewLng = newLng;
                }
                render();
              };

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
        initRadiusMeters,
    )
}
