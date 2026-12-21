package com.carhub.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.domain.OsmRoadContributorEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.CarTouchNumpadDialog
import com.carhub.app.ui.components.NumpadPreset
import com.carhub.app.ui.components.OdoDialogRequest
import com.carhub.app.ui.components.buildOdoCalibrationPreview
import com.carhub.app.ui.components.formatNumpadInitialValue
import com.carhub.app.ui.components.resolveCurrentGpsLocation
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.launch
import java.time.LocalDate

private val FLOOR_PRESETS = listOf("B2", "B1", "G", "1F", "2F", "3F", "4F", "ลานกลางแจ้ง")
private val TIMER_PRESETS_MIN = listOf(30, 60, 120, 180, 240)

@Composable
fun TripsParkingScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    hasLocationPermission: Boolean = true,
    isLocationEnabled: Boolean = true,
    onRequestLocationPermission: () -> Unit = {},
    onOpenLocationSettings: () -> Unit = {},
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
    onReconcileTrips: (Double) -> Unit,
    onSaveParking: (Double, Double, String, Int) -> Unit,
    onUpdateParkingDetails: (String, String, String, Int) -> Unit,
    onLogTravelExpense: (TollOtherCategory, String, Double, String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeParking = state.parkingLogs.firstOrNull { it.isActive } ?: state.parkingLogs.firstOrNull()

    var odoCheckpointText by remember(state.liveEstimatedOdoKm) {
        mutableStateOf(formatNumpadInitialValue(state.liveEstimatedOdoKm))
    }
    var pillarText by remember(activeParking?.id) { mutableStateOf(activeParking?.floorZonePillar.orEmpty()) }
    var timerText by remember(activeParking?.id) { mutableStateOf((activeParking?.timerMinutes ?: 120).toString()) }
    var latText by remember(activeParking?.id) { mutableStateOf((activeParking?.lat ?: 13.7465).toString()) }
    var lngText by remember(activeParking?.id) { mutableStateOf((activeParking?.lng ?: 100.5347).toString()) }
    var isFetchingGps by remember { mutableStateOf(false) }
    var gpsStatusNote by remember { mutableStateOf<String?>(null) }
    var odoDialogRequest by remember { mutableStateOf<OdoDialogRequest?>(null) }
    var showTravelDialog by remember { mutableStateOf(false) }

    fun openOdoDialog(isAfterParking: Boolean, overrideInitialKm: Double? = null) {
        val activeVeh = state.activeVehicle ?: return
        val activeRawKm = if (state.activeDrive.isRecording && state.activeDrive.vehicleId == activeVeh.id) {
            state.activeDrive.rawGpsKm
        } else {
            0.0
        }
        val pendingRawKm = state.tripLogs.filter { !it.isReconciled }.sumOf { it.rawGpsKm } + activeRawKm
        odoDialogRequest = OdoDialogRequest(
            isAfterParking = isAfterParking,
            initialOdoKm = overrideInitialKm ?: state.liveEstimatedOdoKm,
            pendingRawKm = pendingRawKm,
        )
    }

    val travelLogs = state.tollsOther.filter { it.category != TollOtherCategory.CAR_WASH }
    val travelTotal = travelLogs.sumOf { it.amount }
    val cleanTrips = state.tripLogs.filterNot(OdoReconciliationEngine::isInitialOdoBaselineSpike)
    val earliestFuelOdo = state.fuelLogs.mapNotNull { it.odometerKm.takeIf { odo -> odo > 0.0 } }.minOrNull()
    val startingOdoKm = state.activeVehicle?.resolvedInitialOdoKm(earliestFuelOdo) ?: 0.0
    val drivenSinceInitialKm = (state.liveEstimatedOdoKm - startingOdoKm).coerceAtLeast(0.0)

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && activeParking != null) {
            onUpdateParkingDetails(
                activeParking.id,
                pillarText,
                uri.toString(),
                timerText.toIntOrNull() ?: 120,
            )
        }
    }

    @Composable
    fun ActiveDriveCard() {
        val activeDrive = state.activeDrive
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (activeDrive.isRecording) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (activeDrive.isRecording) {
                        "Active Drive (${activeDrive.vehicleName.ifBlank { state.activeVehicle?.name ?: "Vehicle" }})"
                    } else {
                        "Auto-Trip & Android Auto / จอรถ"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                val triggerNames = activeDrive.activeTriggers.joinToString(" + ") { it.name }.ifBlank { "-" }
                val aaLabel = if (state.androidAutoStatus != AndroidAutoStatus.NOT_CONNECTED) {
                    "Android Auto: เชื่อมต่ออยู่"
                } else {
                    "Android Auto: ยังไม่เชื่อมต่อ"
                }
                Text(
                    text = if (activeDrive.isRecording) {
                        "กำลังบันทึกทริป ($triggerNames) • ${formatMoney2Dec(activeDrive.rawGpsKm)} km GPS • ${activeDrive.liveSpeedKmh.toInt()} km/h"
                    } else {
                        "$aaLabel • พร้อมบันทึกทริปอัตโนมัติ (Bluetooth / AA / จอรถ)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (activeDrive.isRecording) {
                    Button(
                        onClick = {
                            openOdoDialog(isAfterParking = true)
                            val dLat = activeDrive.lastLat
                            val dLng = activeDrive.lastLng
                            if (dLat != null && dLng != null) {
                                onSaveParking(dLat, dLng, pillarText.ifBlank { "จุดจอด GPS" }, timerText.toIntOrNull() ?: 120)
                            } else if (hasLocationPermission && isLocationEnabled) {
                                scope.launch {
                                    val loc = resolveCurrentGpsLocation(context)
                                    if (loc != null) {
                                        onSaveParking(loc.latitude, loc.longitude, pillarText.ifBlank { "จุดจอด GPS" }, timerText.toIntOrNull() ?: 120)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("บันทึกจุดจอด & ปรับเทียบ ODO", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onStopDriveTrip,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) {
                        Text("หยุดจับทริปโดยไม่ปรับเทียบ")
                    }
                } else {
                    Button(
                        onClick = onStartDriveTrip,
                        enabled = state.activeVehicle != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("เริ่มบันทึกทริปตอนนี้", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    @Composable
    fun ParkingLocatorCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Parking Locator & Pillar Photo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            if (!hasLocationPermission) {
                                gpsStatusNote = "กรุณาอนุญาตสิทธิ์ GPS เพื่อดึงพิกัดปัจจุบัน"
                                onRequestLocationPermission()
                                return@FilledTonalButton
                            }
                            if (!isLocationEnabled) {
                                gpsStatusNote = "กรุณาเปิดสวิตช์ GPS ของเครื่อง"
                                onOpenLocationSettings()
                                return@FilledTonalButton
                            }
                            isFetchingGps = true
                            gpsStatusNote = "กำลังค้นหาพิกัด GPS จริง..."
                            scope.launch {
                                val loc = resolveCurrentGpsLocation(context)
                                isFetchingGps = false
                                if (loc != null) {
                                    latText = String.format(java.util.Locale.US, "%.6f", loc.latitude)
                                    lngText = String.format(java.util.Locale.US, "%.6f", loc.longitude)
                                    onSaveParking(
                                        loc.latitude,
                                        loc.longitude,
                                        pillarText.ifBlank { "จุดจอด GPS" },
                                        timerText.toIntOrNull() ?: 120,
                                    )
                                    gpsStatusNote = "บันทึกพิกัด GPS ปัจจุบันสำเร็จ (${latText}, ${lngText})"
                                    openOdoDialog(isAfterParking = true)
                                } else {
                                    gpsStatusNote = "ไม่พบสัญญาณ GPS — ตรวจสอบสิทธิ์ตำแหน่งหรือระบุพิกัดเอง"
                                }
                            }
                        },
                        enabled = !isFetchingGps && state.activeVehicle != null,
                        modifier = Modifier.heightIn(min = 46.dp),
                    ) {
                        if (isFetchingGps) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("บันทึก GPS ปัจจุบัน")
                    }
                }

                gpsStatusNote?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }

                if (activeParking != null) {
                    Text(
                        text = "Spot: ${"%.5f".format(activeParking.lat)}, ${"%.5f".format(activeParking.lng)} • Trigger: ${activeParking.triggerSource.name}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (activeParking.localPhotoPath.isNotBlank()) {
                        Text(
                            text = "Pillar Photo Attached: ${activeParking.localPhotoPath.take(40)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FLOOR_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = pillarText == preset,
                            onClick = { pillarText = preset },
                            label = { Text(preset, fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }

                OutlinedTextField(
                    value = pillarText,
                    onValueChange = { pillarText = it },
                    label = { Text("ชั้น / โซน / เสาจอด (Floor / Zone / Pillar)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it },
                        label = { Text("Lat") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = lngText,
                        onValueChange = { lngText = it },
                        label = { Text("Lng") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TIMER_PRESETS_MIN.forEach { mins ->
                        FilterChip(
                            selected = timerText == mins.toString(),
                            onClick = { timerText = mins.toString() },
                            label = { Text("${mins}m", fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }

                OutlinedTextField(
                    value = timerText,
                    onValueChange = { timerText = it },
                    label = { Text("Parking Timer (minutes)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (activeParking != null) {
                                onUpdateParkingDetails(activeParking.id, pillarText, "", timerText.toIntOrNull() ?: 0)
                            } else {
                                onSaveParking(
                                    latText.toDoubleOrNull() ?: 13.7465,
                                    lngText.toDoubleOrNull() ?: 100.5347,
                                    pillarText,
                                    timerText.toIntOrNull() ?: 120,
                                )
                                openOdoDialog(isAfterParking = true)
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text(if (activeParking != null) "อัปเดตจุดจอด" else "บันทึกจุดจอด")
                    }
                    OutlinedButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        enabled = activeParking != null,
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("แนบรูปเสาจอด")
                    }
                }
                if (activeParking != null) {
                    OutlinedButton(
                        onClick = {
                            val navUri = ParkingAndGeofenceEngine.buildGoogleMapsWalkingUri(activeParking.lat, activeParking.lng)
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(navUri)))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("1-Tap Google Maps Walking Nav to Car")
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { OsmRoadContributorEngine.openOsmContributeForParking(context, activeParking) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("🌍 ปักหมุดที่จอดช่วย OpenStreetMap", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    @Composable
    fun OdoReconcileCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ODO Proportional Reconciliation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Last Confirmed: ${formatMoney2Dec(state.activeVehicle?.lastConfirmedOdoKm ?: 0.0)} km • Pending trips: ${state.tripLogs.count { !it.isReconciled }}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = odoCheckpointText,
                        onValueChange = { odoCheckpointText = it },
                        label = { Text("Confirmed Dashboard ODO") },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    openOdoDialog(
                                        isAfterParking = false,
                                        overrideInitialKm = odoCheckpointText.toDoubleOrNull(),
                                    )
                                }
                            ) {
                                Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลข ODO")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        onClick = { odoCheckpointText.toDoubleOrNull()?.let(onReconcileTrips) },
                        modifier = Modifier.heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("Reconcile")
                    }
                }
            }
        }
    }

    @Composable
    fun TravelExpensesCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ค่าการเดินทาง (M-Pass / Easy Pass / M-Flow / ค่าจอด)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "ยอดรวมปี ${state.activeYear}: ฿${formatCurrencyComma(travelTotal)} (${travelLogs.size} รายการ) • ส่งเข้า Money Expense Hub",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = { showTravelDialog = true },
                        modifier = Modifier.heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("+ บันทึกค่าเดินทาง")
                    }
                }
            }
        }
    }

    if (windowSpec.isTwoPane) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1.05f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { ActiveDriveCard() }
                item { TravelExpensesCard() }
                item { ParkingLocatorCard() }
                item { OdoReconcileCard() }
            }
            LazyColumn(
                modifier = Modifier.weight(0.95f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = "ประวัติค่าเดินทาง (${travelLogs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(travelLogs.take(15), key = { it.id }) { toll ->
                    TravelExpenseItemCard(toll = toll)
                }
                item {
                    Text(
                        text = "Trip Logs: Raw GPS / OBD vs Adjusted ODO (${cleanTrips.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(cleanTrips) { trip ->
                    TripLogItemCard(trip = trip)
                }
                state.activeVehicle?.let { veh ->
                    item {
                        StartingOdoBaselineRowCard(
                            vehicleName = veh.name,
                            startingOdoKm = startingOdoKm,
                            drivenSinceInitialKm = drivenSinceInitialKm,
                        )
                    }
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { ActiveDriveCard() }
            item { TravelExpensesCard() }
            item { ParkingLocatorCard() }
            item { OdoReconcileCard() }
            if (travelLogs.isNotEmpty()) {
                item {
                    Text(
                        text = "ประวัติค่าเดินทาง (${travelLogs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(travelLogs.take(15), key = { it.id }) { toll ->
                    TravelExpenseItemCard(toll = toll)
                }
            }
            item {
                Text(
                    text = "Trip Logs: Raw GPS / OBD vs Adjusted ODO (${cleanTrips.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(cleanTrips) { trip ->
                TripLogItemCard(trip = trip)
            }
            state.activeVehicle?.let { veh ->
                item {
                    StartingOdoBaselineRowCard(
                        vehicleName = veh.name,
                        startingOdoKm = startingOdoKm,
                        drivenSinceInitialKm = drivenSinceInitialKm,
                    )
                }
            }
        }
    }

    if (showTravelDialog) {
        AddTravelExpenseDialog(
            onDismiss = { showTravelDialog = false },
            onSave = { cat, title, amount, date, note ->
                onLogTravelExpense(cat, title, amount, date, note)
                showTravelDialog = false
            },
        )
    }

    val activeOdoRequest = odoDialogRequest
    val activeVehicle = state.activeVehicle
    if (activeOdoRequest != null && activeVehicle != null) {
        CarTouchNumpadDialog(
            title = if (activeOdoRequest.isAfterParking) {
                "ปรับ ODO ที่จอด (${activeVehicle.name})"
            } else {
                "ยืนยันเลขไมล์หน้าปัด (ODO Reconciliation)"
            },
            subtitle = if (activeOdoRequest.isAfterParking) {
                if (state.activeDrive.isRecording) {
                    "บันทึกจุดจอดแล้ว • ยังจับ ODO ต่อจนกว่าจะกดปรับเทียบ (ยืนยันล่าสุด ${formatMoney2Dec(activeVehicle.lastConfirmedOdoKm)} km)"
                } else {
                    "บันทึกจุดจอดแล้ว • ไมล์คาดการณ์ที่จอด ${formatMoney2Dec(activeOdoRequest.initialOdoKm)} km (ยืนยันล่าสุด ${formatMoney2Dec(activeVehicle.lastConfirmedOdoKm)} km)"
                }
            } else {
                null
            },
            initialValue = formatNumpadInitialValue(activeOdoRequest.initialOdoKm),
            unitLabel = "km",
            isLandscapeWide = windowSpec.isTwoPane,
            presets = listOf(
                NumpadPreset("-5", delta = -5.0),
                NumpadPreset("-1", delta = -1.0),
                NumpadPreset("+1", delta = +1.0),
                NumpadPreset("+5", delta = +5.0),
            ),
            previewProvider = { typed ->
                buildOdoCalibrationPreview(
                    typedOdoKm = typed,
                    lastConfirmedOdoKm = activeVehicle.lastConfirmedOdoKm,
                    previousRatio = activeVehicle.odoScaleRatio,
                    pendingRawKm = activeOdoRequest.pendingRawKm,
                    isAfterParking = activeOdoRequest.isAfterParking,
                )
            },
            confirmLabel = when {
                activeOdoRequest.isAfterParking && state.activeDrive.isRecording -> "ปรับเทียบ ODO & จบทริป"
                activeOdoRequest.isAfterParking -> "บันทึก ODO ที่จอด"
                else -> "เทียบไมล์ทริป"
            },
            dismissLabel = when {
                activeOdoRequest.isAfterParking && state.activeDrive.isRecording -> "ข้าม (จับต่อ)"
                activeOdoRequest.isAfterParking -> "ข้าม"
                else -> "ปิด"
            },
            onDismiss = { odoDialogRequest = null },
            onConfirm = { picked ->
                odoCheckpointText = formatNumpadInitialValue(picked)
                onReconcileTrips(picked)
                odoDialogRequest = null
            },
        )
    }
}

@Composable
private fun StartingOdoBaselineRowCard(
    vehicleName: String,
    startingOdoKm: Double,
    drivenSinceInitialKm: Double,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "🏁 เลขไมล์เริ่มต้น (Starting ODO)",
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "จุดตั้งต้นของ $vehicleName • ขับสะสมจากจุดเริ่มต้น +${formatCurrencyComma(drivenSinceInitialKm)} km",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                text = "${formatCurrencyComma(startingOdoKm)} km",
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun TripLogItemCard(trip: com.carhub.app.data.local.TripLogEntity) {
    val context = LocalContext.current
    val hasGpx = remember(trip.id) { OsmRoadContributorEngine.getTripGpxFile(context, trip.id).exists() }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${trip.startTime.take(16)} (${trip.triggerSource.name})",
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (trip.isReconciled) "Reconciled" else "Pending",
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Raw GPS: ${formatMoney2Dec(trip.rawGpsKm)} km • OBD: ${formatMoney2Dec(trip.obdDistanceKm)} km -> Adjusted: ${formatMoney2Dec(trip.adjustedOdoKm)} km (×${trip.scaleFactor})",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "Checkpoint: ${formatMoney2Dec(trip.checkpointStart)} -> ${formatMoney2Dec(trip.checkpointEnd)} km",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hasGpx) {
                TextButton(
                    onClick = { OsmRoadContributorEngine.shareTripGpxToOsm(context, trip.id) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text("🌍 แชร์ .GPX ขึ้น OSM (ตัดเขตบ้านแล้ว)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TravelExpenseItemCard(toll: com.carhub.app.data.local.TollsOtherEntity) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${toll.date} • ${toll.title}", fontWeight = FontWeight.SemiBold)
                Text(
                    text = "${toll.category.labelTh}${if (toll.note.isNotBlank()) " • ${toll.note}" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("฿${formatCurrencyComma(toll.amount)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun AddTravelExpenseDialog(
    onDismiss: () -> Unit,
    onSave: (TollOtherCategory, String, Double, String, String) -> Unit,
) {
    val travelCategories = listOf(
        TollOtherCategory.M_PASS,
        TollOtherCategory.EASY_PASS,
        TollOtherCategory.M_FLOW,
        TollOtherCategory.PARKING,
        TollOtherCategory.FINE,
        TollOtherCategory.OTHER,
    )
    var category by remember { mutableStateOf(TollOtherCategory.M_PASS) }
    var isTopUp by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("[M-Pass ผ่านด่าน] ") }
    var amount by remember { mutableStateOf("50.00") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var note by remember { mutableStateOf("") }

    fun rebuildPrefixTitle(cat: TollOtherCategory, topUp: Boolean): String = when (cat) {
        TollOtherCategory.M_PASS -> if (topUp) "[M-Pass เติมเงิน] " else "[M-Pass ผ่านด่าน] "
        TollOtherCategory.EASY_PASS -> if (topUp) "[Easy Pass เติมเงิน] " else "[Easy Pass ผ่านด่าน] "
        TollOtherCategory.M_FLOW -> "[M-Flow ผ่านด่าน] "
        else -> "${cat.labelTh} "
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("บันทึกค่าการเดินทาง (M-Pass / ทางด่วน / จอด)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    travelCategories.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = {
                                category = cat
                                title = rebuildPrefixTitle(cat, isTopUp)
                            },
                            label = { Text(cat.labelTh) },
                        )
                    }
                }
                if (category == TollOtherCategory.M_PASS || category == TollOtherCategory.EASY_PASS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !isTopUp,
                            onClick = {
                                isTopUp = false
                                title = rebuildPrefixTitle(category, false)
                            },
                            label = { Text("หักผ่านด่าน") },
                        )
                        FilterChip(
                            selected = isTopUp,
                            onClick = {
                                isTopUp = true
                                amount = "500.00"
                                title = rebuildPrefixTitle(category, true)
                            },
                            label = { Text("เติมเงินเข้าบัตร") },
                        )
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("30", "50", "70", "100", "300", "500").forEach { preset ->
                        FilterChip(
                            selected = amount.toDoubleOrNull()?.toInt()?.toString() == preset,
                            onClick = { amount = "$preset.00" },
                            label = { Text("฿$preset") },
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("รายละเอียด / ด่านที่ผ่าน") }, singleLine = true)
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("จำนวนเงิน (฿)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("วันที่ (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("หมายเหตุ") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(category, title.trim().ifBlank { category.labelTh }, amount.toDoubleOrNull() ?: 0.0, date, note) }) {
                Text("บันทึก & ส่งเข้า Money Expense")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )
}
