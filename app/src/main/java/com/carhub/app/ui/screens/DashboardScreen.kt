package com.carhub.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.LocalCarWash
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Toll
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.ui.adaptive.CarHubLayoutClass
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.CarHubAnatomyCard
import com.carhub.app.ui.components.CarHubCockpitMapCard
import com.carhub.app.ui.components.CarHubNowPlayingCard
import com.carhub.app.ui.components.CarTouchNumpadDialog
import com.carhub.app.ui.components.DrivingSummaryChartCard
import com.carhub.app.ui.components.NumpadPreset
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.delay
import java.time.LocalDate

@Composable
fun DashboardScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    hasLocationPermission: Boolean = true,
    isLocationEnabled: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    onOpenLocationSettings: () -> Unit = {},
    onNavigate: (CarHubTab) -> Unit,
    onRolloverYear: (Int) -> Unit,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
    onQuickWash: () -> Unit,
    onQuickSaveParking: () -> Unit,
    onReconcileTrips: (Double) -> Unit,
    onLogQuickToll: (TollOtherCategory, String, Double, String, String) -> Unit,
    onEnableHeadUnitAutoTrip: () -> Unit,
    onSyncCloudNow: () -> Unit = {},
) {
    val context = LocalContext.current
    val vehicle = state.activeVehicle
    val currentCalendarYear = LocalDate.now().year
    val nextRolloverYear = maxOf(state.activeYear + 1, currentCalendarYear)
    val showRolloverBanner = currentCalendarYear > state.activeYear

    val urgentForecasts = state.forecasts.filter { it.isOverdue || it.isDueSoon }
    val hasOverdue = urgentForecasts.any { it.isOverdue }

    var showOdoNumpad by remember { mutableStateOf(false) }
    var showQuickTollDialog by remember { mutableStateOf(false) }
    var showAnalyticsOnRight by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var standbyGpsSpeedKmh by remember { mutableDoubleStateOf(0.0) }

    LaunchedEffect(state.activeDrive.isRecording, state.activeDrive.startedAtEpochMs) {
        if (!state.activeDrive.isRecording || state.activeDrive.startedAtEpochMs <= 0L) {
            elapsedSec = 0L
        } else {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - state.activeDrive.startedAtEpochMs) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    val openMapsAction: () -> Unit = {
        val gmmIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")).apply {
            setPackage("com.google.android.apps.maps")
        }
        runCatching { context.startActivity(gmmIntent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com")))
            }
        }
    }

    val launchCompanionMediaApp: (String, String) -> Unit = { pkg, fallbackWebUrl ->
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launchIntent != null) {
            runCatching { context.startActivity(launchIntent) }.onFailure {
                pm.getLaunchIntentForPackage(pkg)?.let { normal ->
                    normal.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(normal) }
                }
            }
        } else {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(fallbackWebUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    val activeSpotForMap = state.parkingLogs.firstOrNull { it.isActive } ?: state.parkingLogs.firstOrNull()
    val liveSpeedForMap = if (state.activeDrive.isRecording) {
        state.activeDrive.liveSpeedKmh
    } else {
        state.liveObdSnapshot?.speedKmh ?: standbyGpsSpeedKmh
    }

    if (windowSpec.isTwoPane) {
        // RHD Full Tablet Cockpit:
        // Left Column = Companion Media Quick-Launch (YT Music / YouTube) + Telemetry & Now Playing
        // Right Column (closest to RHD driver) = Exact 4-Row Minimalist Cockpit (GPS Live -> ODO/ODO Est -> Map -> จอดรถ | เติมน้ำมัน)
        Row(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(0.42f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TopLeftTelemetryPanelCard(
                    state = state,
                    elapsedSeconds = elapsedSec,
                    standbySpeedKmh = standbyGpsSpeedKmh,
                    urgentForecasts = urgentForecasts,
                    hasOverdue = hasOverdue,
                    onNavigateSettings = { onNavigate(CarHubTab.SETTINGS) },
                    onNavigateObd = { onNavigate(CarHubTab.OBD) },
                    onNavigateMaintenance = { onNavigate(CarHubTab.MAINTENANCE) },
                    onNavigateFuel = { onNavigate(CarHubTab.FUEL) },
                    onStartDriveTrip = onStartDriveTrip,
                    onStopDriveTrip = onStopDriveTrip,
                    onOdoCalibrateClick = { showOdoNumpad = true },
                    onParkClick = onQuickSaveParking,
                    onTollClick = { showQuickTollDialog = true },
                    onWashClick = onQuickWash,
                    onEnableHeadUnitAutoTrip = onEnableHeadUnitAutoTrip,
                    modifier = Modifier.weight(0.54f).fillMaxWidth(),
                )

                CarHubNowPlayingCard(
                    modifier = Modifier.weight(0.46f).fillMaxWidth(),
                )
            }

            Box(modifier = Modifier.weight(0.58f).fillMaxHeight()) {
                if (!showAnalyticsOnRight) {
                    MinimalFourRowCarCockpit(
                        state = state,
                        activeSpotLat = activeSpotForMap?.lat,
                        activeSpotLng = activeSpotForMap?.lng,
                        activeSpotLabel = activeSpotForMap?.floorZonePillar,
                        liveSpeedKmh = liveSpeedForMap,
                        hasLocationPermission = hasLocationPermission,
                        isLocationEnabled = isLocationEnabled,
                        onRequestLocationPermission = onRequestLocationPermission,
                        onOpenLocationSettings = onOpenLocationSettings,
                        onStandbySpeedChange = { standbyGpsSpeedKmh = it },
                        showAnalyticsToggle = true,
                        onToggleAnalytics = { showAnalyticsOnRight = true },
                        onToggleGpsTrip = {
                            if (state.activeDrive.isRecording) onStopDriveTrip() else onStartDriveTrip()
                        },
                        onOdoEstClick = { showOdoNumpad = true },
                        onParkNow = {
                            if (state.activeDrive.isRecording) {
                                onStopDriveTrip()
                            } else {
                                onQuickSaveParking()
                            }
                        },
                        onFuelNow = { onNavigate(CarHubTab.FUEL) },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledTonalButton(
                                    onClick = { showAnalyticsOnRight = false },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("กลับไปหน้าแผนที่ (ขวา)", fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = "สถิติขับขี่ & งบซ่อมบำรุง",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        if (showRolloverBanner) {
                            item {
                                YearlyRolloverCard(
                                    activeYear = state.activeYear,
                                    nextYear = nextRolloverYear,
                                    onRollover = { onRolloverYear(nextRolloverYear) },
                                )
                            }
                        }
                        if (urgentForecasts.isNotEmpty()) {
                            item {
                                MaintenanceAlertCard(
                                    urgentForecasts = urgentForecasts,
                                    hasOverdue = hasOverdue,
                                    onViewAll = { onNavigate(CarHubTab.MAINTENANCE) },
                                )
                            }
                        }
                        item {
                            DrivingSummaryChartCard(
                                summary = state.drivingSummary,
                                isAutomotive = true,
                            )
                        }
                        item {
                            HubOutboxSummaryCard(state = state)
                        }
                    }
                }
            }
        }
    } else if (windowSpec.layoutClass == CarHubLayoutClass.HEAD_UNIT_SPLIT) {
        // 50:50 Split-Screen / Compact Head-Unit Pane: STRICT 4-ROW FULL-HEIGHT NON-SCROLLING COCKPIT
        MinimalFourRowCarCockpit(
            state = state,
            activeSpotLat = activeSpotForMap?.lat,
            activeSpotLng = activeSpotForMap?.lng,
            activeSpotLabel = activeSpotForMap?.floorZonePillar,
            liveSpeedKmh = liveSpeedForMap,
            hasLocationPermission = hasLocationPermission,
            isLocationEnabled = isLocationEnabled,
            onRequestLocationPermission = onRequestLocationPermission,
            onOpenLocationSettings = onOpenLocationSettings,
            onStandbySpeedChange = { standbyGpsSpeedKmh = it },
            showAnalyticsToggle = false,
            onToggleAnalytics = {},
            onToggleGpsTrip = {
                if (state.activeDrive.isRecording) onStopDriveTrip() else onStartDriveTrip()
            },
            onOdoEstClick = { showOdoNumpad = true },
            onParkNow = {
                if (state.activeDrive.isRecording) {
                    onStopDriveTrip()
                } else {
                    onQuickSaveParking()
                }
            },
            onFuelNow = { onNavigate(CarHubTab.FUEL) },
            modifier = Modifier.fillMaxSize().padding(10.dp),
        )
    } else {
        val outerPad = if (windowSpec.isAutomotiveSizing) 14.dp else 16.dp
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = outerPad, end = outerPad, top = outerPad, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showRolloverBanner) {
                item {
                    YearlyRolloverCard(
                        activeYear = state.activeYear,
                        nextYear = nextRolloverYear,
                        onRollover = { onRolloverYear(nextRolloverYear) },
                    )
                }
            }

            run {
                val activeParkingSpot = state.parkingLogs.firstOrNull { it.isActive }
                val homeArrivalName = state.pendingHomeOdoPrompt?.homeGeofenceName ?: state.activeDrive.arrivedHomeGeofenceName
                val fuelSpentThisCar = state.fuelLogs.sumOf { it.totalCost }
                val maintSpentThisCar = state.maintenanceLogs.sumOf { it.totalCost }
                val tollsSpentThisCar = state.tollsOther.sumOf { it.amount }
                val totalInvestedThisCar = fuelSpentThisCar + maintSpentThisCar + tollsSpentThisCar

                if (!homeArrivalName.isNullOrBlank()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A2417)),
                            border = BorderStroke(1.5.dp, Color(0xFF22C55E)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "เข้าเขต $homeArrivalName — เตรียมจอดก่อนดับเครื่อง",
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color(0xFF4ADE80),
                                        fontSize = 13.5.sp,
                                    )
                                    Text(
                                        text = "ODO จบประเมิน ${"%,.0f".format(state.liveEstimatedOdoKm)} กม. • แตะยืนยัน/ปรับให้ตรงหน้าปัด",
                                        fontSize = 11.5.sp,
                                        color = Color(0xFFD1FAE5),
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = { showOdoNumpad = true },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF22C55E),
                                        contentColor = Color(0xFF051B0E),
                                    ),
                                ) {
                                    Text("ยืนยัน ODO", fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }

                item {
                    LiveTrackingStatusBanner(
                        state = state,
                        hasVehicle = vehicle != null,
                        onStartDriveTrip = onStartDriveTrip,
                        onStopDriveTrip = onStopDriveTrip,
                    )
                }

                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (vehicle == null) {
                                Text("ยังไม่มีรถยนต์ในระบบ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "เพิ่มรถคันแรกและเลือก Bluetooth เครื่องเสียงรถเพื่อให้ CarHub จับทริปและบันทึกที่จอดอัตโนมัติ",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = { onNavigate(CarHubTab.SETTINGS) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Text("+ เพิ่มรถยนต์คันแรก", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${vehicle.name} • ${vehicle.plateNumber.ifBlank { "-" }}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "${vehicle.makeModel} (${vehicle.fuelMode.name}) • GPS Ratio ×${"%.3f".format(vehicle.odoScaleRatio)}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                activeParkingSpot?.let { spot ->
                                    Surface(
                                        onClick = {
                                            val walkUri = Uri.parse("google.navigation:q=${spot.lat},${spot.lng}&mode=w")
                                            val mapIntent = Intent(Intent.ACTION_VIEW, walkUri).apply {
                                                setPackage("com.google.android.apps.maps")
                                            }
                                            runCatching { context.startActivity(mapIntent) }.onFailure {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${spot.lat},${spot.lng}"))
                                                    )
                                                }
                                            }
                                        },
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                                Icon(
                                                    imageVector = Icons.Default.LocalParking,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "จุดจอด: ${spot.floorZonePillar.ifBlank { "พิกัด GPS ล่าสุด" }}",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Text(
                                                text = "นำทางไปรถ",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    MetricTile(
                                        label = "เลขไมล์ (กม.)",
                                        value = "%,.0f".format(state.liveEstimatedOdoKm),
                                        modifier = Modifier.weight(1.1f),
                                    )
                                    MetricTile(
                                        label = if (vehicle.fuelMode == VehicleFuelMode.EV) "กม./kWh" else "กม./ลิตร",
                                        value = formatMoney2Dec(state.avgKmPerUnit),
                                        modifier = Modifier.weight(0.95f),
                                    )
                                    MetricTile(
                                        label = "ต้นทุน/กม.",
                                        value = "฿${formatMoney2Dec(state.avgCostPerKm)}",
                                        modifier = Modifier.weight(0.95f),
                                    )
                                }

                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "เงินที่ลงไปในรถคันนี้ (${state.activeYear})",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                text = buildString {
                                                    append("น้ำมัน ฿${"%,.0f".format(fuelSpentThisCar)} • ซ่อม ฿${"%,.0f".format(maintSpentThisCar)}")
                                                    if (tollsSpentThisCar > 0.0) {
                                                        append(" • อื่นๆ ฿${"%,.0f".format(tollsSpentThisCar)}")
                                                    }
                                                },
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = "฿${formatCurrencyComma(totalInvestedThisCar)}",
                                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Visual X-Ray Car & Parts Health Anatomy directly on Mobile Overview
                if (vehicle != null) {
                    item {
                        CarHubAnatomyCard(
                            forecasts = state.forecasts,
                            maintenanceLogs = state.maintenanceLogs,
                            totalSpentThisVehicleBaht = totalInvestedThisCar,
                            compactMode = true,
                            onOpenFullMaintenance = { onNavigate(CarHubTab.MAINTENANCE) },
                        )
                    }
                }

                // Prominent Thumb-Friendly 1-Tap Quick Action Strip (>= 48.dp touch targets)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "ทางลัดใช้งานประจำวัน",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onNavigate(CarHubTab.FUEL) },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            ) {
                                Icon(Icons.Default.LocalGasStation, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (vehicle?.fuelMode == VehicleFuelMode.EV) "ชาร์จไฟ EV" else "เติมน้ำมัน",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FilledTonalButton(
                                onClick = onQuickSaveParking,
                                enabled = vehicle != null,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            ) {
                                Icon(Icons.Default.LocalParking, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "บันทึกจุดจอด",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { showOdoNumpad = true },
                                enabled = vehicle != null,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            ) {
                                Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "อัปเดตไมล์ ODO",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            FilledTonalButton(
                                onClick = { onNavigate(CarHubTab.EMERGENCY) },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Emergency,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "เอกสารฉุกเฉิน",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onSyncCloudNow,
                                enabled = !state.isCloudSyncing,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1.1f).heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (state.isCloudSyncing) "กำลังซิงค์..." else "ซิงค์ข้อมูล",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                onClick = { showQuickTollDialog = true },
                                enabled = vehicle != null,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                modifier = Modifier.weight(0.95f).heightIn(min = 48.dp),
                            ) {
                                Text("+ ทางด่วน", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onQuickWash,
                                enabled = vehicle != null,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                modifier = Modifier.weight(0.95f).heightIn(min = 48.dp),
                            ) {
                                Text("+ ล้างรถ", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (urgentForecasts.isNotEmpty()) {
                item {
                    MaintenanceAlertCard(
                        urgentForecasts = urgentForecasts,
                        hasOverdue = hasOverdue,
                        onViewAll = { onNavigate(CarHubTab.MAINTENANCE) },
                    )
                }
            }

            item {
                DrivingSummaryChartCard(
                    summary = state.drivingSummary,
                    isAutomotive = windowSpec.isAutomotiveSizing,
                )
            }

            item {
                HubOutboxSummaryCard(state = state)
            }
        }
    }

    if (showOdoNumpad && vehicle != null) {
        val initialOdo = if (state.liveEstimatedOdoKm % 1.0 == 0.0) {
            state.liveEstimatedOdoKm.toInt().toString()
        } else {
            formatMoney2Dec(state.liveEstimatedOdoKm)
        }
        val pendingRawKm = state.tripLogs.filter { !it.isReconciled }.sumOf { it.rawGpsKm } +
            if (state.activeDrive.isRecording && state.activeDrive.vehicleId == vehicle.id) state.activeDrive.rawGpsKm else 0.0
        CarTouchNumpadDialog(
            title = "เทียบเลขไมล์หน้าปัดรถ (${vehicle.name})",
            initialValue = initialOdo,
            unitLabel = "km",
            isLandscapeWide = windowSpec.isTwoPane,
            presets = listOf(
                NumpadPreset("-5", delta = -5.0),
                NumpadPreset("-1", delta = -1.0),
                NumpadPreset("+1", delta = +1.0),
                NumpadPreset("+5", delta = +5.0),
            ),
            previewProvider = { typed ->
                if (typed != null && typed > vehicle.lastConfirmedOdoKm && pendingRawKm >= 0.5) {
                    val segScale = (typed - vehicle.lastConfirmedOdoKm) / pendingRawKm
                    val newRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
                        previousRatio = vehicle.odoScaleRatio,
                        segmentScaleFactor = segScale,
                        sumRawGpsKm = pendingRawKm,
                    )
                    "ปรับ GPS Ratio เป็น ×${"%.4f".format(newRatio)}"
                } else {
                    "ไมล์ยืนยันล่าสุด ${formatMoney2Dec(vehicle.lastConfirmedOdoKm)} km"
                }
            },
            confirmLabel = "บันทึก & ปรับ Ratio",
            onDismiss = { showOdoNumpad = false },
            onConfirm = { newOdo ->
                onReconcileTrips(newOdo)
                showOdoNumpad = false
            },
        )
    }

    if (showQuickTollDialog) {
        QuickTollPresetDialog(
            isLandscapeWide = windowSpec.isTwoPane,
            onDismiss = { showQuickTollDialog = false },
            onSubmit = { cat, title, amount ->
                onLogQuickToll(cat, title, amount, LocalDate.now().toString(), "Quick logged from Cockpit")
                showQuickTollDialog = false
            },
        )
    }
}

@Composable
private fun TopLeftTelemetryPanelCard(
    state: CarHubUiState,
    elapsedSeconds: Long,
    standbySpeedKmh: Double,
    urgentForecasts: List<com.carhub.app.domain.ScheduleForecast>,
    hasOverdue: Boolean,
    onNavigateSettings: () -> Unit,
    onNavigateObd: () -> Unit,
    onNavigateMaintenance: () -> Unit,
    onNavigateFuel: () -> Unit,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
    onOdoCalibrateClick: () -> Unit,
    onParkClick: () -> Unit,
    onTollClick: () -> Unit,
    onWashClick: () -> Unit,
    onEnableHeadUnitAutoTrip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vehicle = state.activeVehicle
    val drive = state.activeDrive
    val latestObd = state.obdTelemetry.firstOrNull()
    val snap = state.liveObdSnapshot
    val coolantC = snap?.coolantTempC ?: latestObd?.coolantTempC
    val batteryV = snap?.batteryVoltage ?: latestObd?.batteryVoltage
    val displaySpeed = if (drive.isRecording) {
        drive.liveSpeedKmh.toInt()
    } else {
        (snap?.speedKmh ?: standbySpeedKmh).toInt()
    }
    val psiSchedule = state.schedules.firstOrNull { it.itemKey == "tire_pressure" }
    val psiText = if (psiSchedule?.frontPsiTarget != null) {
        "${psiSchedule.frontPsiTarget.toInt()}/${psiSchedule.rearPsiTarget?.toInt() ?: psiSchedule.frontPsiTarget.toInt()}"
    } else {
        "33/32"
    }

    val pulseTransition = rememberInfiniteTransition(label = "topLeftPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(animation = tween(850), repeatMode = RepeatMode.Reverse),
        label = "topLeftPulseAlpha",
    )

    Card(
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        colors = CardDefaults.cardColors(
            containerColor = if (drive.isRecording) Color(0xFF042F2E) else MaterialTheme.colorScheme.surface,
        ),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 215.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(if (compact) 10.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
            ) {
                if (vehicle == null) {
                    Text("ยังไม่มีรถยนต์ในระบบ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "เพิ่มรถคันแรกเพื่อแสดงค่าความเร็ว ODO และบันทึกทริป",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onNavigateSettings,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Text("+ เพิ่มรถยนต์คันแรก", fontWeight = FontWeight.Bold)
                    }
                    return@Column
                }

                // Header: Vehicle + Status + Compact Start/Stop button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .alpha(if (drive.isRecording) pulseAlpha else 1f)
                                    .background(
                                        if (drive.isRecording) Color(0xFF34D399) else MaterialTheme.colorScheme.primary,
                                        CircleShape,
                                    ),
                            )
                            Text(
                                text = vehicle.plateNumber.ifBlank { vehicle.name },
                                fontSize = if (compact) 13.sp else 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = if (drive.isRecording) {
                                val triggerNames = drive.activeTriggers.joinToString("+") { triggerShortLabel(it) }
                                "GPS REC ($triggerNames) • ${formatDuration(elapsedSeconds)}"
                            } else {
                                "Ratio ×${"%.3f".format(vehicle.odoScaleRatio)} • พร้อมจับทริป"
                            },
                            fontSize = if (compact) 10.sp else 11.sp,
                            color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }

                    if (drive.isRecording) {
                        Button(
                            onClick = onStopDriveTrip,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(if (compact) 36.dp else 42.dp),
                        ) {
                            Text("จบทริป", fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onStartDriveTrip,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(if (compact) 36.dp else 42.dp),
                        ) {
                            Text("จับทริป GPS", fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Primary Speed + Live ODO Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = if (drive.isRecording) Color(0xFF064E3B) else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(0.85f),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = if (compact) 5.dp else 8.dp)) {
                            Text(
                                text = "ความเร็ว",
                                fontSize = if (compact) 10.sp else 11.sp,
                                color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "$displaySpeed",
                                    fontSize = if (compact) 22.sp else 30.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "km/h",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (drive.isRecording) Color(0xFF6EE7B7) else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(bottom = if (compact) 3.dp else 5.dp),
                                )
                            }
                        }
                    }

                    Surface(
                        color = if (drive.isRecording) Color(0xFF064E3B) else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.15f),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = if (compact) 5.dp else 8.dp)) {
                            Text(
                                text = if (drive.isRecording) "ทริป +${formatMoney2Dec(drive.estimatedOdoKmDelta)} km" else "เลขไมล์ ODO",
                                fontSize = if (compact) 10.sp else 11.sp,
                                color = if (drive.isRecording) Color(0xFF34D399) else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (drive.isRecording) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                            Text(
                                text = "${"%,.1f".format(state.liveEstimatedOdoKm)} km",
                                fontSize = if (compact) 17.sp else 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

            // 4 Compact Telemetry Sub-Tiles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InstrumentSubTile(
                    label = "หม้อน้ำ",
                    value = coolantC?.let { "${it.toInt()}°C" } ?: "-",
                    isRecording = drive.isRecording,
                    isAlert = coolantC != null && coolantC >= 105.0,
                    onClick = onNavigateObd,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = "แบต",
                    value = batteryV?.let { "${formatMoney2Dec(it)}V" } ?: "-",
                    isRecording = drive.isRecording,
                    isAlert = batteryV != null && (batteryV < 12.1 || batteryV > 14.8),
                    onClick = onNavigateObd,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = if (vehicle.fuelMode == VehicleFuelMode.EV) "km/kWh" else "กม./ล.",
                    value = formatMoney2Dec(state.avgKmPerUnit),
                    isRecording = drive.isRecording,
                    isAlert = false,
                    onClick = onNavigateFuel,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = "PSI • ฿/กม.",
                    value = "$psiText • ฿${formatMoney2Dec(state.avgCostPerKm)}",
                    isRecording = drive.isRecording,
                    isAlert = false,
                    onClick = onNavigateMaintenance,
                    modifier = Modifier.weight(1.35f),
                )
            }

            if (urgentForecasts.isNotEmpty()) {
                Surface(
                    onClick = onNavigateMaintenance,
                    color = if (hasOverdue) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val top = urgentForecasts.first()
                    Text(
                        text = "⚠ ${top.schedule.titleTh} (${urgentForecasts.size} รายการ) • แตะดู",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (hasOverdue) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Quick Action Chips Row (all reachable in 1 tap from Top-Left)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = false,
                    onClick = onOdoCalibrateClick,
                    label = { Text("เทียบไมล์ ODO", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                )
                FilterChip(
                    selected = false,
                    onClick = onNavigateFuel,
                    label = { Text("+ น้ำมัน/EV", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                )
                FilterChip(
                    selected = false,
                    onClick = onParkClick,
                    label = { Text("จุดจอด GPS", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                )
                FilterChip(
                    selected = false,
                    onClick = onTollClick,
                    label = { Text("+ ทางด่วน", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                )
                FilterChip(
                    selected = false,
                    onClick = onWashClick,
                    label = { Text("+ ล้างรถ", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                )
                if (!state.autoTripOnHeadUnitBoot) {
                    FilterChip(
                        selected = true,
                        onClick = onEnableHeadUnitAutoTrip,
                        label = { Text("เปิด Auto-Trip จอรถ", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    )
                }
            }
        }
    }
}
}

@Composable
private fun InCarInstrumentClusterCard(
    state: CarHubUiState,
    elapsedSeconds: Long,
    isAutomotive: Boolean,
    onNavigateSettings: () -> Unit,
    onNavigateObd: () -> Unit,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
) {
    val vehicle = state.activeVehicle
    val drive = state.activeDrive
    val latestObd = state.obdTelemetry.firstOrNull()
    val snap = state.liveObdSnapshot
    val coolantC = snap?.coolantTempC ?: latestObd?.coolantTempC
    val batteryV = snap?.batteryVoltage ?: latestObd?.batteryVoltage
    val displaySpeed = if (drive.isRecording) {
        drive.liveSpeedKmh.toInt()
    } else {
        (snap?.speedKmh ?: 0.0).toInt()
    }
    val psiSchedule = state.schedules.firstOrNull { it.itemKey == "tire_pressure" }
    val psiText = if (psiSchedule?.frontPsiTarget != null) {
        "${psiSchedule.frontPsiTarget.toInt()}/${psiSchedule.rearPsiTarget?.toInt() ?: psiSchedule.frontPsiTarget.toInt()}"
    } else {
        "33/32"
    }

    val pulseTransition = rememberInfiniteTransition(label = "cockpitPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(animation = tween(850), repeatMode = RepeatMode.Reverse),
        label = "cockpitPulseAlpha",
    )

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (drive.isRecording) Color(0xFF042F2E) else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vehicle == null) {
                Text("ยังไม่มีรถยนต์ในระบบ", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "เพิ่มรถยนต์คันแรกเพื่อเปิดใช้งานค็อกพิทจอรถ จับทริป GPS และบันทึกที่จอดอัตโนมัติ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onNavigateSettings,
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                ) {
                    Text("+ เพิ่มรถยนต์คันแรก", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${vehicle.name} • ${vehicle.plateNumber.ifBlank { vehicle.makeModel }}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${vehicle.makeModel} (${vehicle.fuelMode.name}) • Ratio ×${"%.3f".format(vehicle.odoScaleRatio)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    color = if (drive.isRecording) Color(0xFF065F46) else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .alpha(if (drive.isRecording) pulseAlpha else 1f)
                                .background(
                                    if (drive.isRecording) Color(0xFF34D399) else MaterialTheme.colorScheme.primary,
                                    CircleShape,
                                ),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val triggerNames = drive.activeTriggers.joinToString("+") { triggerShortLabel(it) }
                        Text(
                            text = if (drive.isRecording) "REC ($triggerNames)" else "STANDBY",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = if (drive.isRecording) Color(0xFF064E3B) else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = "ความเร็ว (GPS/OBD)",
                            fontSize = 11.sp,
                            color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "$displaySpeed",
                                fontSize = if (isAutomotive) 38.sp else 32.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "km/h",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (drive.isRecording) Color(0xFF6EE7B7) else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                    }
                }

                Surface(
                    color = if (drive.isRecording) Color(0xFF064E3B) else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1.1f),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(
                            text = if (drive.isRecording) "ระยะทริปนี้ • ${formatDuration(elapsedSeconds)}" else "ไมล์ประเมินปัจจุบัน (ODO)",
                            fontSize = 11.sp,
                            color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            text = if (drive.isRecording) {
                                "+${formatMoney2Dec(drive.estimatedOdoKmDelta)} km"
                            } else {
                                "${"%,.1f".format(state.liveEstimatedOdoKm)} km"
                            },
                            fontSize = if (isAutomotive) 26.sp else 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (drive.isRecording) Color(0xFF34D399) else MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                        if (drive.isRecording) {
                            Text(
                                text = "ODO ${"%,.1f".format(state.liveEstimatedOdoKm)} km",
                                fontSize = 12.sp,
                                color = Color(0xFFD1FAE5),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InstrumentSubTile(
                    label = "หม้อน้ำ",
                    value = coolantC?.let { "${it.toInt()}°C" } ?: "-",
                    isRecording = drive.isRecording,
                    isAlert = coolantC != null && coolantC >= 105.0,
                    onClick = onNavigateObd,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = "แบต/ชาร์จ",
                    value = batteryV?.let { "${formatMoney2Dec(it)}V" } ?: "-",
                    isRecording = drive.isRecording,
                    isAlert = batteryV != null && (batteryV < 12.1 || batteryV > 14.8),
                    onClick = onNavigateObd,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = if (vehicle.fuelMode == VehicleFuelMode.EV) "km/kWh" else "กม./ลิตร",
                    value = formatMoney2Dec(state.avgKmPerUnit),
                    isRecording = drive.isRecording,
                    isAlert = false,
                    onClick = null,
                    modifier = Modifier.weight(1f),
                )
                InstrumentSubTile(
                    label = "฿/กม. • PSI",
                    value = "฿${formatMoney2Dec(state.avgCostPerKm)} • $psiText",
                    isRecording = drive.isRecording,
                    isAlert = false,
                    onClick = null,
                    modifier = Modifier.weight(1.25f),
                )
            }

            if (drive.isRecording) {
                Button(
                    onClick = onStopDriveTrip,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                ) {
                    Text("จบทริป & บันทึกจุดจอดอัตโนมัติ", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onStartDriveTrip,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                ) {
                    Icon(Icons.Default.GpsFixed, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("เริ่มจับทริป GPS ทันที", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun InstrumentSubTile(
    label: String,
    value: String,
    isRecording: Boolean,
    isAlert: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        isAlert -> MaterialTheme.colorScheme.errorContainer
        isRecording -> Color(0xFF065F46)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when {
        isAlert -> MaterialTheme.colorScheme.onErrorContainer
        isRecording -> Color.White
        else -> MaterialTheme.colorScheme.onSurface
    }
    val subFg = when {
        isAlert -> MaterialTheme.colorScheme.onErrorContainer
        isRecording -> Color(0xFFA7F3D0)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        color = bg,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Text(text = label, fontSize = 10.sp, color = subFg, maxLines = 1)
            Text(text = value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
        }
    }
}

@Composable
private fun InCarQuickActionsGrid(
    hasVehicle: Boolean,
    buttonHeightDp: Int,
    onFuelClick: () -> Unit,
    onParkClick: () -> Unit,
    onOdoCalibrateClick: () -> Unit,
    onTollClick: () -> Unit,
    onWashClick: () -> Unit,
    onMapsClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "ทางลัดสำหรับใช้งานในรถ (Quick Cockpit Actions)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCockpitTile(
                icon = Icons.Default.LocalGasStation,
                label = "เติมน้ำมัน / EV",
                enabled = true,
                heightDp = buttonHeightDp,
                onClick = onFuelClick,
                modifier = Modifier.weight(1f),
            )
            QuickCockpitTile(
                icon = Icons.Default.LocalParking,
                label = "บันทึกจุดจอด GPS",
                enabled = hasVehicle,
                heightDp = buttonHeightDp,
                onClick = onParkClick,
                modifier = Modifier.weight(1f),
            )
            QuickCockpitTile(
                icon = Icons.Default.Speed,
                label = "เทียบไมล์ ODO",
                enabled = hasVehicle,
                heightDp = buttonHeightDp,
                onClick = onOdoCalibrateClick,
                modifier = Modifier.weight(1f),
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCockpitTile(
                icon = Icons.Default.Toll,
                label = "ทางด่วน / M-Flow",
                enabled = hasVehicle,
                heightDp = buttonHeightDp,
                onClick = onTollClick,
                modifier = Modifier.weight(1f),
            )
            QuickCockpitTile(
                icon = Icons.Default.LocalCarWash,
                label = "ล้างรถด่วน 280฿",
                enabled = hasVehicle,
                heightDp = buttonHeightDp,
                onClick = onWashClick,
                modifier = Modifier.weight(1f),
            )
            QuickCockpitTile(
                icon = Icons.Default.Map,
                label = "เปิด Google Maps",
                enabled = true,
                heightDp = buttonHeightDp,
                onClick = onMapsClick,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickCockpitTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    heightDp: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        modifier = modifier.height(heightDp.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QuickTollPresetDialog(
    isLandscapeWide: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (TollOtherCategory, String, Double) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(TollOtherCategory.M_PASS) }
    var selectedAmount by remember { mutableStateOf("50") }
    var showNumpad by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("บันทึกค่าทางด่วน / ที่จอดด่วน", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        TollOtherCategory.M_PASS to "M-Pass",
                        TollOtherCategory.EASY_PASS to "Easy Pass",
                        TollOtherCategory.M_FLOW to "M-Flow",
                        TollOtherCategory.PARKING to "ค่าจอดรถ",
                    ).forEach { (cat, label) ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }
                Text("เลือกยอดด่วน (฿):", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(30, 50, 60, 80, 100, 300).forEach { amt ->
                        FilterChip(
                            selected = selectedAmount == amt.toString(),
                            onClick = { selectedAmount = amt.toString() },
                            label = { Text("${amt}฿", fontWeight = FontWeight.Bold) },
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showNumpad = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                ) {
                    Icon(Icons.Default.Dialpad, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("กำหนดยอดเอง: ฿$selectedAmount", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = selectedAmount.toDoubleOrNull() ?: 50.0
                    val title = when (selectedCategory) {
                        TollOtherCategory.M_PASS -> "M-Pass Toll"
                        TollOtherCategory.M_FLOW -> "M-Flow Toll"
                        TollOtherCategory.PARKING -> "Parking Fee"
                        else -> "Easy Pass Toll"
                    }
                    onSubmit(selectedCategory, title, amt)
                },
                modifier = Modifier.heightIn(min = 50.dp),
            ) {
                Text("บันทึก ฿$selectedAmount", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("ยกเลิก") }
        },
    )

    if (showNumpad) {
        CarTouchNumpadDialog(
            title = "ยอดค่าทางด่วน / ที่จอด (฿)",
            initialValue = selectedAmount,
            unitLabel = "฿",
            isLandscapeWide = isLandscapeWide,
            presets = listOf(
                NumpadPreset("30฿", value = "30"),
                NumpadPreset("50฿", value = "50"),
                NumpadPreset("60฿", value = "60"),
                NumpadPreset("80฿", value = "80"),
                NumpadPreset("100฿", value = "100"),
                NumpadPreset("300฿", value = "300"),
            ),
            onDismiss = { showNumpad = false },
            onConfirm = { picked ->
                selectedAmount = if (picked % 1.0 == 0.0) picked.toInt().toString() else formatMoney2Dec(picked)
                showNumpad = false
            },
        )
    }
}

@Composable
private fun YearlyRolloverCard(
    activeYear: Int,
    nextYear: Int,
    onRollover: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "พร้อมขึ้นปีใหม่ (${activeYear}_CarHub → ${nextYear}_CarHub)",
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "ยกยอดข้อมูลรถยนต์ เลขไมล์ล่าสุด ตารางซ่อมบำรุง พื้นที่บ้าน/ที่ทำงาน และเอกสารฉุกเฉินสู่สมุดงานปี $nextYear ในปุ่มเดียว",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onRollover, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("ยกยอดสู่ ${nextYear}_CarHub ทันที")
            }
        }
    }
}

@Composable
private fun MaintenanceAlertCard(
    urgentForecasts: List<com.carhub.app.domain.ScheduleForecast>,
    hasOverdue: Boolean,
    onViewAll: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (hasOverdue) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            }
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = if (hasOverdue) Icons.Default.WarningAmber else Icons.Default.Build,
                        contentDescription = null,
                        tint = if (hasOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hasOverdue) {
                            "เลยกำหนด / ใกล้ถึงรอบซ่อมบำรุง (${urgentForecasts.size} รายการ)"
                        } else {
                            "ใกล้ถึงรอบซ่อมบำรุงแล้ว (${urgentForecasts.size} รายการ)"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                }
                TextButton(
                    onClick = onViewAll,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("ดูทั้งหมด", fontWeight = FontWeight.Bold)
                }
            }

            urgentForecasts.take(3).forEach { f ->
                val remKmText = f.remainingKm?.let { rem ->
                    if (rem <= 0.0) "เลย ${-rem.toInt()} km" else "อีก ${rem.toInt()} km"
                }
                val remDaysText = f.remainingDays?.let { d ->
                    if (d <= 0L) "เลย ${-d} วัน" else "อีก $d วัน"
                }
                val dueDetail = listOfNotNull(remKmText, remDaysText).joinToString(" / ")
                Text(
                    text = "• ${f.schedule.titleTh}: $dueDetail",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun HubOutboxSummaryCard(state: CarHubUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "คิวซิงค์รายจ่าย Money Expense (HUB_OUTBOX)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            val pending = state.hubOutbox.count { it.status == "pending_review" }
            Text(
                text = "สะสม ${state.hubOutbox.size} รายการ (รอตรวจสอบ $pending รายการ) • sourceApp: car_hub",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LiveTrackingStatusBanner(
    state: CarHubUiState,
    hasVehicle: Boolean,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
) {
    val drive = state.activeDrive
    val aaConnected = state.androidAutoStatus != AndroidAutoStatus.NOT_CONNECTED
    val pulseTransition = rememberInfiniteTransition(label = "gpsPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(animation = tween(900), repeatMode = RepeatMode.Reverse),
        label = "gpsPulseAlpha",
    )

    val containerColor = when {
        drive.isRecording -> Color(0xFF064E3B)
        aaConnected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            ) {
                if (drive.isRecording) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .alpha(pulseAlpha)
                            .background(Color(0xFF34D399), CircleShape),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Default.GpsFixed,
                        contentDescription = "GPS Active",
                        tint = Color(0xFF34D399),
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.GpsNotFixed,
                        contentDescription = "GPS Standby",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    val triggerNames = drive.activeTriggers.joinToString("+") { triggerShortLabel(it) }
                    Text(
                        text = when {
                            drive.isRecording -> "App ทำงานอยู่ • จับ GPS ($triggerNames)"
                            aaConnected -> "เชื่อมต่อ Android Auto อยู่ • พร้อมจับ GPS"
                            else -> "พร้อมทำงาน • รอจับ GPS อัตโนมัติ (BT / AA / จอรถ)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (drive.isRecording) {
                            val gpsFixStr = if (drive.lastLat != null) "ล็อกพิกัด GPS แล้ว" else "กำลังหาพิกัด GPS..."
                            "${formatMoney2Dec(drive.rawGpsKm)} km • ${drive.liveSpeedKmh.toInt()} km/h • $gpsFixStr"
                        } else {
                            "เริ่มบันทึกอัตโนมัติทันทีเมื่อเชื่อม Bluetooth รถ หรือ Android Auto"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (drive.isRecording) Color(0xFFA7F3D0) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (drive.isRecording) {
                Button(
                    onClick = onStopDriveTrip,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("จบทริป")
                }
            } else {
                FilledTonalButton(
                    onClick = onStartDriveTrip,
                    enabled = hasVehicle,
                ) {
                    Text("เริ่มจับ GPS")
                }
            }
        }
    }
}

private fun triggerShortLabel(trigger: TriggerSource): String = when (trigger) {
    TriggerSource.ANDROID_AUTO -> "AA"
    TriggerSource.BT_STEREO -> "BT"
    TriggerSource.OBD_AUTO -> "OBD"
    TriggerSource.HEAD_UNIT -> "จอรถ"
    TriggerSource.MANUAL -> "Manual"
    TriggerSource.UNLOGGED_BUCKET -> "Auto"
}

private fun formatDuration(totalSec: Long): String {
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Exact 4-Row Minimalist In-Car Cockpit (Split-Screen & Full Tablet Right Pane):
 * 1. GPS Live (plus automatic Headlight Day/Night indicator)
 * 2. ODO : <confirmed> | ODO Est : <live estimated>
 * 3. Live GPS Map (with Home Geofence Pre-Arrival End-ODO banner before engine shutoff)
 * 4. จอดรถ | เติมน้ำมัน
 */
@Composable
private fun MinimalFourRowCarCockpit(
    state: CarHubUiState,
    activeSpotLat: Double?,
    activeSpotLng: Double?,
    activeSpotLabel: String?,
    liveSpeedKmh: Double,
    hasLocationPermission: Boolean,
    isLocationEnabled: Boolean,
    onRequestLocationPermission: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onStandbySpeedChange: (Double) -> Unit,
    showAnalyticsToggle: Boolean,
    onToggleAnalytics: () -> Unit,
    onToggleGpsTrip: () -> Unit,
    onOdoEstClick: () -> Unit,
    onParkNow: () -> Unit,
    onFuelNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDarkCockpit = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val isRecording = state.activeDrive.isRecording
    val baseOdo = state.activeVehicle?.lastConfirmedOdoKm ?: state.liveEstimatedOdoKm
    val estOdo = state.liveEstimatedOdoKm
    val homePromptName = state.pendingHomeOdoPrompt?.homeGeofenceName ?: state.activeDrive.arrivedHomeGeofenceName

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Row 1: GPS Live
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isRecording) {
                        if (isDarkCockpit) Color(0xFF14532D).copy(alpha = 0.72f) else Color(0xFFDCFCE7)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isRecording) Color(0xFF22C55E) else MaterialTheme.colorScheme.outline,
                    ),
                    modifier = Modifier.clickable { onToggleGpsTrip() },
                ) {
                    Text(
                        text = if (isRecording) "● GPS Live" else "○ GPS พร้อมบันทึก",
                        color = if (isRecording) {
                            if (isDarkCockpit) Color(0xFF4ADE80) else Color(0xFF166534)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }

                Text(
                    text = if (isDarkCockpit) "โหมดกลางคืน (เปิดไฟ)" else "โหมดสู้แดด (ปิดไฟ)",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (showAnalyticsToggle) {
                TextButton(
                    onClick = onToggleAnalytics,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("สถิติ", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Row 2: ODO : 240,012 | ODO Est : 240,035
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ODO :",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "%,.0f".format(baseOdo),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isDarkCockpit) Color(0xFF0A1F14) else Color(0xFFECFDF5),
                border = BorderStroke(1.5.dp, Color(0xFF22C55E).copy(alpha = if (isDarkCockpit) 0.55f else 0.85f)),
                modifier = Modifier.weight(1f).clickable { onOdoEstClick() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ODO Est :",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDarkCockpit) Color(0xFF86EFAC) else Color(0xFF166534),
                    )
                    Text(
                        text = "%,.0f".format(estOdo),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isDarkCockpit) Color(0xFF4ADE80) else Color(0xFF15803D),
                        maxLines = 1,
                    )
                }
            }
        }

        // Row 3: แผนที่ (fills all remaining vertical space cleanly + Geofence Pre-Arrival End-ODO banner)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CarHubCockpitMapCard(
                liveLat = state.activeDrive.lastLat,
                liveLng = state.activeDrive.lastLng,
                liveHeadingDeg = state.activeDrive.liveHeadingDeg,
                activeParkingLat = activeSpotLat,
                activeParkingLng = activeSpotLng,
                activeParkingLabel = activeSpotLabel,
                speedKmh = liveSpeedKmh,
                onSwitchToAnalytics = onToggleAnalytics,
                minimalOverlay = true,
                hasLocationPermission = hasLocationPermission,
                isLocationEnabled = isLocationEnabled,
                onRequestLocationPermission = onRequestLocationPermission,
                onOpenLocationSettings = onOpenLocationSettings,
                onStandbySpeedChange = onStandbySpeedChange,
                modifier = Modifier.fillMaxSize(),
            )

            if (!homePromptName.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isDarkCockpit) Color(0xFF0A2417).copy(alpha = 0.94f) else Color(0xFFDCFCE7).copy(alpha = 0.96f),
                    border = BorderStroke(1.5.dp, Color(0xFF22C55E)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clickable { onOdoEstClick() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "เข้าเขต $homePromptName — เตรียมจอด (แตะยืนยัน ODO จบ)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDarkCockpit) Color(0xFF86EFAC) else Color(0xFF14532D),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "%,.0f".format(estOdo),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isDarkCockpit) Color.White else Color(0xFF14532D),
                        )
                    }
                }
            }
        }

        // Row 4: จอดรถ | เติมน้ำมัน
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onParkNow,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color(0xFF090D16),
                ),
                modifier = Modifier.weight(1f).heightIn(min = 54.dp),
            ) {
                Text("จอดรถ", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }

            OutlinedButton(
                onClick = onFuelNow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.weight(1f).heightIn(min = 54.dp),
            ) {
                Text("เติมน้ำมัน", fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}
