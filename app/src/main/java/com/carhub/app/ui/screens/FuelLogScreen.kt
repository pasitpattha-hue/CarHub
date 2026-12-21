package com.carhub.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.core.content.ContextCompat
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.FuelConsumptionEngine
import com.carhub.app.domain.NearbyStationResult
import com.carhub.app.domain.OdoSanityGuard
import com.carhub.app.domain.ThaiFuelStationCatalog
import com.carhub.app.domain.ThaiStationBrand
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.CarTouchNumpadDialog
import com.carhub.app.ui.components.NumpadPreset
import com.carhub.app.ui.components.resolveCurrentGpsLocation
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

private val QUICK_AMOUNT_PRESETS = listOf(300, 500, 800, 1000, 1500)

private enum class FuelNumpadField {
    ODO,
    AMOUNT,
    PRICE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FuelLogScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    onReadObdFuelTicks: () -> Unit,
    onAddFuelLog: (
        date: String,
        odoKm: Double,
        totalCost: Double,
        pricePerUnit: Double,
        isFullTank: Boolean,
        ticksBefore: Double,
        ticksAfter: Double,
        station: String,
        grade: String,
    ) -> Unit,
    onUpdateGaugeConfig: (totalTicks: Int, allowHalfTicks: Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val vehicle = state.activeVehicle
    val fuelMode = vehicle?.fuelMode ?: VehicleFuelMode.GASOLINE
    val isEv = fuelMode == VehicleFuelMode.EV
    val unitLabel = if (isEv) "kWh" else "ลิตร"
    val totalTicks = vehicle?.gaugeTotalTicks ?: 10
    val allowHalfTicks = vehicle?.gaugeAllowHalfTicks ?: true
    val latestLog = state.fuelLogs.firstOrNull()

    val brandOptions = remember(fuelMode) { ThaiFuelStationCatalog.brandsFor(fuelMode) }
    val defaultBrand = remember(vehicle?.id, fuelMode, latestLog?.stationName) {
        val lastStation = latestLog?.stationName.orEmpty()
        if (lastStation.isNotBlank()) {
            ThaiFuelStationCatalog.matchBrandFromText(lastStation)
        } else {
            brandOptions.first()
        }
    }

    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var odoText by remember(vehicle?.id, state.liveEstimatedOdoKm) {
        mutableStateOf(
            if (state.liveEstimatedOdoKm % 1.0 == 0.0) {
                state.liveEstimatedOdoKm.toInt().toString()
            } else {
                formatMoney2Dec(state.liveEstimatedOdoKm)
            }
        )
    }
    var amountText by remember(fuelMode) { mutableStateOf("500") }
    var priceText by remember(vehicle?.id, fuelMode, latestLog?.pricePerUnit) {
        val initialPrice = latestLog?.pricePerUnit?.takeIf { it > 0.0 }
            ?: if (isEv) 7.50 else 36.50
        mutableStateOf(formatMoney2Dec(initialPrice))
    }

    var selectedBrand by remember(defaultBrand, fuelMode) { mutableStateOf(defaultBrand) }
    var customBranchText by remember(vehicle?.id) { mutableStateOf("") }
    var brandDropdownExpanded by remember { mutableStateOf(false) }

    val gradeOptions = remember(selectedBrand, fuelMode) {
        ThaiFuelStationCatalog.gradesFor(selectedBrand, fuelMode)
    }
    var gradeText by remember(vehicle?.id, fuelMode, selectedBrand) {
        val lastGrade = latestLog?.fuelGrade.orEmpty()
        val picked = if (lastGrade.isNotBlank()) {
            ThaiFuelStationCatalog.pickBestMatchingGrade(lastGrade, selectedBrand, fuelMode)
        } else {
            gradeOptions.first()
        }
        mutableStateOf(picked)
    }
    var gradeDropdownExpanded by remember { mutableStateOf(false) }

    var isFindingStation by remember { mutableStateOf(false) }
    var nearbyStations by remember { mutableStateOf<List<NearbyStationResult>>(emptyList()) }
    var nearbyStatusText by remember { mutableStateOf<String?>(null) }

    var isFullTank by remember { mutableStateOf(true) }
    var ticksBefore by remember { mutableDoubleStateOf(3.0) }
    var ticksAfter by remember(totalTicks) { mutableDoubleStateOf(totalTicks.toDouble()) }
    var activeNumpadField by remember { mutableStateOf<FuelNumpadField?>(null) }
    var showExtraStationAndTicks by remember { mutableStateOf(false) }
    var showGaugeConfigDialog by remember { mutableStateOf(false) }

    LaunchedEffect(totalTicks, allowHalfTicks) {
        ticksBefore = FuelConsumptionEngine.snapTicks(ticksBefore, totalTicks, allowHalfTicks)
        ticksAfter = if (isFullTank) {
            totalTicks.toDouble()
        } else {
            FuelConsumptionEngine.snapTicks(ticksAfter, totalTicks, allowHalfTicks)
        }
    }

    val obdTicks = state.liveObdSnapshot?.fuelTicks
    val enteredOdo = odoText.toDoubleOrNull() ?: 0.0
    val enteredAmount = amountText.toDoubleOrNull() ?: 0.0
    val enteredPrice = priceText.toDoubleOrNull() ?: 0.0
    val computedUnits = FuelConsumptionEngine.computeUnitsFromAmount(enteredAmount, enteredPrice)

    val earliestFuelOdo = state.fuelLogs.mapNotNull { it.odometerKm.takeIf { odo -> odo > 0.0 } }.minOrNull()
    val startingOdoKm = vehicle?.resolvedInitialOdoKm(earliestFuelOdo) ?: 0.0
    val drivenSinceInitialKm = (state.liveEstimatedOdoKm - startingOdoKm).coerceAtLeast(0.0)

    val sanityPreview = if (vehicle != null && enteredOdo > 0.0 && vehicle.lastConfirmedOdoKm > 0.0) {
        OdoSanityGuard.validate(vehicle.lastConfirmedOdoKm, enteredOdo, fuelMode)
    } else {
        emptyList()
    }

    fun selectStationResult(station: NearbyStationResult) {
        selectedBrand = station.brand
        customBranchText = station.displayName
        gradeText = ThaiFuelStationCatalog.pickBestMatchingGrade(gradeText, station.brand, fuelMode)
    }

    fun fetchNearbyStationsFromGps() {
        isFindingStation = true
        nearbyStatusText = "กำลังค้นหาปั๊มจากพิกัด GPS ปัจจุบัน..."
        scope.launch {
            val loc = resolveCurrentGpsLocation(context)
            if (loc == null) {
                isFindingStation = false
                nearbyStatusText = "ไม่พบสัญญาณ GPS — เลือกปั๊มจากรายการด้านล่างได้เลย"
                return@launch
            }
            val found = ThaiFuelStationCatalog.findNearbyThaiStations(
                lat = loc.latitude,
                lng = loc.longitude,
                isEv = isEv,
            )
            isFindingStation = false
            nearbyStations = found
            if (found.isNotEmpty()) {
                val nearest = found.first()
                selectStationResult(nearest)
                nearbyStatusText = "พบใกล้ที่สุด: ${nearest.displayName} (${nearest.distanceMeters.roundToInt()} ม.)"
            } else {
                nearbyStatusText = "ไม่พบปั๊มในรัศมี 1.5 กม. — เลือกแบรนด์ปั๊มไทยด้านล่างได้เลย"
            }
        }
    }

    val gpsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchNearbyStationsFromGps()
        } else {
            nearbyStatusText = "กรุณาอนุญาตสิทธิ์ตำแหน่ง เพื่อดึงชื่อปั๊มจากแผนที่อัตโนมัติ"
        }
    }

    @Composable
    fun FuelEntryFormCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isEv) "บันทึกชาร์จไฟ EV" else "บันทึกเติมน้ำมัน",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    FilledTonalButton(
                        onClick = {
                            val fine = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_FINE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED
                            val coarse = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (fine || coarse) {
                                fetchNearbyStationsFromGps()
                            } else {
                                gpsPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    )
                                )
                            }
                        },
                        enabled = !isFindingStation,
                        modifier = Modifier.heightIn(min = if (windowSpec.isAutomotiveSizing) 48.dp else 40.dp),
                    ) {
                        if (isFindingStation) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isEv) "หาสถานี EV ใกล้ฉัน" else "หาปั๊มใกล้ฉัน")
                    }
                }

                nearbyStatusText?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (nearbyStations.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        nearbyStations.forEach { st ->
                            val isSelected = customBranchText == st.displayName && selectedBrand == st.brand
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectStationResult(st) },
                                label = { Text("${st.brand.shortName} (${st.distanceMeters.roundToInt()}ม.)") },
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("วันที่") },
                        modifier = Modifier.weight(0.95f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = odoText,
                        onValueChange = { odoText = it },
                        label = { Text("เลขไมล์ ODO (km)") },
                        trailingIcon = {
                            IconButton(onClick = { activeNumpadField = FuelNumpadField.ODO }) {
                                Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลข ODO")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1.15f),
                        singleLine = true,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("จำนวนเงินที่เติม (฿)") },
                        trailingIcon = {
                            IconButton(onClick = { activeNumpadField = FuelNumpadField.AMOUNT }) {
                                Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลขจำนวนเงิน")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text(if (isEv) "ราคา (฿/kWh)" else "ราคาน้ำมัน (฿/ลิตร)") },
                        trailingIcon = {
                            IconButton(onClick = { activeNumpadField = FuelNumpadField.PRICE }) {
                                Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลขราคาต่อหน่วย")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QUICK_AMOUNT_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = amountText == preset.toString(),
                            onClick = { amountText = preset.toString() },
                            label = { Text("${"%,d".format(preset)}฿", fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(
                            text = if (computedUnits > 0.0) {
                                "คำนวณอัตโนมัติ: ${formatMoney2Dec(computedUnits)} $unitLabel (฿${formatCurrencyComma(enteredAmount)} ÷ ฿${formatMoney2Dec(enteredPrice)})"
                            } else {
                                "กรอกจำนวนเงินและราคาต่อหน่วย เพื่อคำนวณปริมาณอัตโนมัติ"
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "ส่งยอดไป \"รอบันทึก\" ใน Money Expense (ไม่ลงบัญชีอัตโนมัติ รอคุณแนบบิลเอง)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val finalStationLabel = when {
                    customBranchText.isNotBlank() && selectedBrand != ThaiStationBrand.OTHER ->
                        "${selectedBrand.shortName} - $customBranchText"
                    customBranchText.isNotBlank() -> customBranchText.trim()
                    else -> selectedBrand.displayNameTh
                }

                Button(
                    onClick = {
                        onAddFuelLog(
                            dateText,
                            enteredOdo,
                            enteredAmount,
                            enteredPrice,
                            isFullTank,
                            ticksBefore,
                            if (isFullTank) totalTicks.toDouble() else ticksAfter,
                            finalStationLabel,
                            gradeText,
                        )
                    },
                    enabled = enteredOdo > 0.0 && enteredAmount > 0.0 && enteredPrice > 0.0 && computedUnits > 0.0,
                    modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                ) {
                    Text(
                        text = if (computedUnits > 0.0) {
                            "บันทึกเติมน้ำมัน ฿${formatCurrencyComma(enteredAmount)} (${formatMoney2Dec(computedUnits)} $unitLabel)"
                        } else {
                            "บันทึกเติมน้ำมัน"
                        },
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                OutlinedButton(
                    onClick = { showExtraStationAndTicks = !showExtraStationAndTicks },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (showExtraStationAndTicks) {
                            "ซ่อนตัวเลือก ปั๊ม • ชนิดน้ำมัน • ขีดเกจ ▲"
                        } else {
                            "ตัวเลือกเพิ่มเติม: ${selectedBrand.shortName} • $gradeText • เต็มถัง ▼"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (showExtraStationAndTicks) {
                ExposedDropdownMenuBox(
                    expanded = brandDropdownExpanded,
                    onExpandedChange = { brandDropdownExpanded = it },
                ) {
                    OutlinedTextField(
                        value = if (customBranchText.isNotBlank() && selectedBrand != ThaiStationBrand.OTHER) {
                            "${selectedBrand.displayNameTh} • $customBranchText"
                        } else {
                            selectedBrand.displayNameTh
                        },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(if (isEv) "สถานีชาร์จ EV" else "ปั๊มน้ำมัน (ไทย)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = brandDropdownExpanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth(),
                        singleLine = true,
                    )
                    ExposedDropdownMenu(
                        expanded = brandDropdownExpanded,
                        onDismissRequest = { brandDropdownExpanded = false },
                    ) {
                        brandOptions.forEach { brand ->
                            DropdownMenuItem(
                                text = { Text(brand.displayNameTh) },
                                onClick = {
                                    selectedBrand = brand
                                    if (brand != ThaiStationBrand.OTHER) {
                                        customBranchText = ""
                                    }
                                    gradeText = ThaiFuelStationCatalog.pickBestMatchingGrade(
                                        currentGrade = gradeText,
                                        targetBrand = brand,
                                        fuelMode = fuelMode,
                                    )
                                    brandDropdownExpanded = false
                                },
                            )
                        }
                    }
                }

                if (selectedBrand == ThaiStationBrand.OTHER) {
                    OutlinedTextField(
                        value = customBranchText,
                        onValueChange = { customBranchText = it },
                        label = { Text("ระบุชื่อปั๊ม / สาขา (ถ้ามี)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }

                ExposedDropdownMenuBox(
                    expanded = gradeDropdownExpanded,
                    onExpandedChange = { gradeDropdownExpanded = it },
                ) {
                    OutlinedTextField(
                        value = gradeText,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(if (isEv) "หัวชาร์จ / เครือข่าย" else "ชนิดน้ำมัน (${selectedBrand.shortName})") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = gradeDropdownExpanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth(),
                        singleLine = true,
                    )
                    ExposedDropdownMenu(
                        expanded = gradeDropdownExpanded,
                        onDismissRequest = { gradeDropdownExpanded = false },
                    ) {
                        gradeOptions.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    gradeText = option
                                    gradeDropdownExpanded = false
                                },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (isEv) "ชาร์จเต็ม (Full)" else "เติมเต็มถัง (Full Tank)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = isFullTank, onCheckedChange = {
                        isFullTank = it
                        if (it) ticksAfter = totalTicks.toDouble()
                    })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เกจก่อนเติม: ${FuelConsumptionEngine.formatTickValue(ticksBefore)}/$totalTicks ขีด",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        enabled = vehicle != null,
                        onClick = { showGaugeConfigDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(
                            text = "ตั้งค่าเกจ: ${totalTicks}ขีด • ${if (allowHalfTicks) "0.5" else "เต็ม"}",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onReadObdFuelTicks()
                            if (obdTicks != null) {
                                ticksBefore = FuelConsumptionEngine.snapTicks(obdTicks, totalTicks, allowHalfTicks)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(
                            text = if (obdTicks != null) "OBD: ${FuelConsumptionEngine.formatTickValue(obdTicks)}" else "OBD 012F",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                TickSliderWithStepButtons(
                    value = ticksBefore,
                    totalTicks = totalTicks,
                    allowHalfTicks = allowHalfTicks,
                    onValueChange = { ticksBefore = it },
                )

                if (!isFullTank) {
                    Text(
                        "เกจหลังเติม: ${FuelConsumptionEngine.formatTickValue(ticksAfter)}/$totalTicks ขีด",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    TickSliderWithStepButtons(
                        value = ticksAfter,
                        totalTicks = totalTicks,
                        allowHalfTicks = allowHalfTicks,
                        onValueChange = { ticksAfter = it },
                    )
                }
                }

                if (sanityPreview.isNotEmpty()) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("ODO Sanity Guard Alert", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            sanityPreview.forEach { issue ->
                                Text("• ${issue.message}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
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
                modifier = Modifier.weight(1.1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { FuelEntryFormCard() }
            }

            LazyColumn(
                modifier = Modifier.weight(0.9f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    FuelEfficiencySummaryCard(
                        isEv = isEv,
                        avgKmPerUnit = state.avgKmPerUnit,
                        avgCostPerKm = state.avgCostPerKm,
                        totalLogs = state.fuelLogs.size,
                    )
                }
                item {
                    Text("Fuel History (${state.fuelLogs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(state.fuelLogs) { log ->
                    FuelLogItemCard(log = log, calc = state.fuelCalculations[log.id], unitLabel = unitLabel)
                }
                if (vehicle != null) {
                    item {
                        FuelStartingOdoBaselineCard(
                            vehicleName = vehicle.name,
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
            item { FuelEntryFormCard() }
            item {
                Text("Fuel History (${state.fuelLogs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(state.fuelLogs) { log ->
                FuelLogItemCard(log = log, calc = state.fuelCalculations[log.id], unitLabel = unitLabel)
            }
            if (vehicle != null) {
                item {
                    FuelStartingOdoBaselineCard(
                        vehicleName = vehicle.name,
                        startingOdoKm = startingOdoKm,
                        drivenSinceInitialKm = drivenSinceInitialKm,
                    )
                }
            }
        }
    }

    activeNumpadField?.let { field ->
        when (field) {
            FuelNumpadField.ODO -> {
                CarTouchNumpadDialog(
                    title = "เลขไมล์หน้าปัด (ODO)",
                    initialValue = odoText,
                    unitLabel = "km",
                    isLandscapeWide = windowSpec.isTwoPane,
                    presets = listOf(
                        NumpadPreset("-5", delta = -5.0),
                        NumpadPreset("-1", delta = -1.0),
                        NumpadPreset("+1", delta = +1.0),
                        NumpadPreset("+5", delta = +5.0),
                    ),
                    onDismiss = { activeNumpadField = null },
                    onConfirm = { picked ->
                        odoText = if (picked % 1.0 == 0.0) picked.toInt().toString() else formatMoney2Dec(picked)
                        activeNumpadField = null
                    },
                )
            }
            FuelNumpadField.AMOUNT -> {
                CarTouchNumpadDialog(
                    title = "จำนวนเงินที่เติม (฿)",
                    initialValue = amountText,
                    unitLabel = "฿",
                    isLandscapeWide = windowSpec.isTwoPane,
                    presets = QUICK_AMOUNT_PRESETS.map { NumpadPreset("${it}฿", value = it.toString()) },
                    previewProvider = { typed ->
                        if (typed != null && typed > 0.0 && enteredPrice > 0.0) {
                            val u = FuelConsumptionEngine.computeUnitsFromAmount(typed, enteredPrice)
                            "ประมาณ ${formatMoney2Dec(u)} $unitLabel"
                        } else null
                    },
                    onDismiss = { activeNumpadField = null },
                    onConfirm = { picked ->
                        amountText = if (picked % 1.0 == 0.0) picked.toInt().toString() else formatMoney2Dec(picked)
                        activeNumpadField = null
                    },
                )
            }
            FuelNumpadField.PRICE -> {
                CarTouchNumpadDialog(
                    title = if (isEv) "ราคาต่อหน่วย (฿/kWh)" else "ราคาน้ำมัน (฿/ลิตร)",
                    initialValue = priceText,
                    unitLabel = if (isEv) "฿/kWh" else "฿/L",
                    isLandscapeWide = windowSpec.isTwoPane,
                    previewProvider = { typed ->
                        if (typed != null && typed > 0.0 && enteredAmount > 0.0) {
                            val u = FuelConsumptionEngine.computeUnitsFromAmount(enteredAmount, typed)
                            "ประมาณ ${formatMoney2Dec(u)} $unitLabel"
                        } else null
                    },
                    onDismiss = { activeNumpadField = null },
                    onConfirm = { picked ->
                        priceText = formatMoney2Dec(picked)
                        activeNumpadField = null
                    },
                )
            }
        }
    }

    if (showGaugeConfigDialog && vehicle != null) {
        FuelGaugeConfigDialog(
            initialTotalTicks = totalTicks,
            initialAllowHalfTicks = allowHalfTicks,
            onDismiss = { showGaugeConfigDialog = false },
            onSave = { nextTicks, nextHalf ->
                onUpdateGaugeConfig(nextTicks, nextHalf)
                ticksBefore = FuelConsumptionEngine.snapTicks(ticksBefore, nextTicks, nextHalf)
                ticksAfter = if (isFullTank) {
                    nextTicks.toDouble()
                } else {
                    FuelConsumptionEngine.snapTicks(ticksAfter, nextTicks, nextHalf)
                }
                showGaugeConfigDialog = false
            },
        )
    }
}

@Composable
private fun FuelGaugeConfigDialog(
    initialTotalTicks: Int,
    initialAllowHalfTicks: Boolean,
    onDismiss: () -> Unit,
    onSave: (totalTicks: Int, allowHalfTicks: Boolean) -> Unit,
) {
    var draftTicks by remember(initialTotalTicks) { mutableIntStateOf(initialTotalTicks.coerceIn(4, 20)) }
    var draftAllowHalf by remember(initialAllowHalfTicks) { mutableStateOf(initialAllowHalfTicks) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ตั้งค่าขีดเกจน้ำมัน", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("จำนวนขีดเต็มถัง: $draftTicks ขีด", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(6, 8, 10, 12, 16).forEach { preset ->
                        FilterChip(
                            selected = draftTicks == preset,
                            onClick = { draftTicks = preset },
                            label = { Text("$preset ขีด", fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { draftTicks = (draftTicks - 1).coerceAtLeast(4) },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text("-1 ขีด", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = { draftTicks = (draftTicks + 1).coerceAtMost(20) },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text("+1 ขีด", fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("รองรับขีดครึ่ง (0.5 ขีด)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "ปิดสำหรับเกจดิจิทัลเต็มขีด เช่น 8 ขีด",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = draftAllowHalf, onCheckedChange = { draftAllowHalf = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(draftTicks, draftAllowHalf) }) {
                Text("บันทึก", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("ยกเลิก") }
        },
    )
}

@Composable
private fun TickSliderWithStepButtons(
    value: Double,
    totalTicks: Int,
    allowHalfTicks: Boolean,
    onValueChange: (Double) -> Unit,
) {
    val step = if (allowHalfTicks) 0.5 else 1.0
    val stepLabel = if (allowHalfTicks) "0.5" else "1"
    val sliderSteps = if (allowHalfTicks) (totalTicks * 2 - 1).coerceAtLeast(0) else (totalTicks - 1).coerceAtLeast(0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            onClick = {
                onValueChange(FuelConsumptionEngine.snapTicks((value - step).coerceAtLeast(0.0), totalTicks, allowHalfTicks))
            },
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.height(48.dp),
        ) {
            Text("-$stepLabel", fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.toFloat().coerceIn(0f, totalTicks.toFloat()),
            onValueChange = {
                onValueChange(FuelConsumptionEngine.snapTicks(it.toDouble(), totalTicks, allowHalfTicks))
            },
            valueRange = 0f..totalTicks.toFloat(),
            steps = sliderSteps,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(
            onClick = {
                onValueChange(FuelConsumptionEngine.snapTicks((value + step).coerceAtMost(totalTicks.toDouble()), totalTicks, allowHalfTicks))
            },
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.height(48.dp),
        ) {
            Text("+$stepLabel", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FuelEfficiencySummaryCard(
    isEv: Boolean,
    avgKmPerUnit: Double,
    avgCostPerKm: Double,
    totalLogs: Int,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = if (isEv) "เฉลี่ย km/kWh" else "อัตราสิ้นเปลืองเฉลี่ย",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = "${formatMoney2Dec(avgKmPerUnit)} ${if (isEv) "km/kWh" else "กม./ลิตร"}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("ต้นทุนเฉลี่ย ($totalLogs ครั้ง)", style = MaterialTheme.typography.labelSmall)
                Text("฿${formatMoney2Dec(avgCostPerKm)} / กม.", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun FuelStartingOdoBaselineCard(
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
                Text("🏁 เลขไมล์เริ่มต้น (Starting ODO)", fontWeight = FontWeight.Bold)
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
private fun FuelLogItemCard(
    log: com.carhub.app.data.local.FuelLogEntity,
    calc: com.carhub.app.domain.FuelCalculationResult?,
    unitLabel: String,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${log.date} • ${log.fuelGrade}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("฿${formatCurrencyComma(log.totalCost)}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            if (log.stationName.isNotBlank()) {
                Text(
                    text = "สถานี: ${log.stationName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val beforeText = log.ticksBefore?.let { FuelConsumptionEngine.formatTickValue(it) } ?: "-"
            val afterText = log.ticksAfter?.let { FuelConsumptionEngine.formatTickValue(it) } ?: "-"
            Text(
                text = "ODO ${"%,.1f".format(log.odometerKm)} km • ${formatMoney2Dec(log.litersOrKwh)} $unitLabel @ ฿${formatMoney2Dec(log.pricePerUnit)} • ขีด $beforeText -> $afterText",
                style = MaterialTheme.typography.bodySmall,
            )
            val kmPerUnit = calc?.kmPerUnit ?: log.computedKmPerUnit
            val costPerKm = calc?.costPerKm ?: log.costPerKm
            Text(
                text = "Method: ${calc?.estimationMethod ?: "LOGGED"} • ${kmPerUnit?.let { "${formatMoney2Dec(it)} km/unit" } ?: "-"} • ${costPerKm?.let { "฿${formatMoney2Dec(it)}/km" } ?: ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (!log.sanityWarning.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text("Warning: ${log.sanityWarning}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
