package com.carhub.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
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
import androidx.core.content.ContextCompat
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.FuelConsumptionEngine
import com.carhub.app.domain.NearbyStationResult
import com.carhub.app.domain.OdoSanityGuard
import com.carhub.app.domain.ThaiFuelStationCatalog
import com.carhub.app.domain.ThaiStationBrand
import com.carhub.app.ui.viewmodel.CarHubUiState
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private val QUICK_AMOUNT_PRESETS = listOf(300, 500, 800, 1000, 1500)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FuelLogScreen(
    state: CarHubUiState,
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val vehicle = state.activeVehicle
    val fuelMode = vehicle?.fuelMode ?: VehicleFuelMode.GASOLINE
    val isEv = fuelMode == VehicleFuelMode.EV
    val unitLabel = if (isEv) "kWh" else "ลิตร"
    val totalTicks = vehicle?.gaugeTotalTicks ?: 10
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
                state.liveEstimatedOdoKm.toString()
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

    val obdTicks = state.liveObdSnapshot?.fuelTicks
    val enteredOdo = odoText.toDoubleOrNull() ?: 0.0
    val enteredAmount = amountText.toDoubleOrNull() ?: 0.0
    val enteredPrice = priceText.toDoubleOrNull() ?: 0.0
    val computedUnits = FuelConsumptionEngine.computeUnitsFromAmount(enteredAmount, enteredPrice)

    val sanityPreview = if (vehicle != null && enteredOdo > 0.0) {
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
            val loc = resolveFuelGpsLocation(context)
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

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = dateText,
                            onValueChange = { dateText = it },
                            label = { Text("วันที่") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = odoText,
                            onValueChange = { odoText = it },
                            label = { Text("เลขไมล์ ODO (km)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            label = { Text("จำนวนเงินที่เติม (฿)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = priceText,
                            onValueChange = { priceText = it },
                            label = { Text(if (isEv) "ราคา (฿/kWh)" else "ราคาน้ำมัน (฿/ลิตร)") },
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
                                label = { Text("${"%,d".format(preset)}฿") },
                            )
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (computedUnits > 0.0) {
                                "ปริมาณที่คำนวณได้: ${formatMoney2Dec(computedUnits)} $unitLabel (จาก ฿${formatCurrencyComma(enteredAmount)} ÷ ฿${formatMoney2Dec(enteredPrice)})"
                            } else {
                                "กรอกจำนวนเงินและราคาต่อหน่วย เพื่อคำนวณปริมาณอัตโนมัติ"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }

                    // Thai Station Brand Dropdown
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

                    // Brand-Aware Fuel Grade Dropdown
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
                            text = "เกจก่อนเติม: $ticksBefore/$totalTicks ขีด",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            onReadObdFuelTicks()
                            if (obdTicks != null) ticksBefore = obdTicks
                        }) {
                            Text(
                                text = if (obdTicks != null) "OBD: $obdTicks" else "OBD 012F",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Slider(
                        value = ticksBefore.toFloat(),
                        onValueChange = {
                            ticksBefore = FuelConsumptionEngine.snapTicks(it.toDouble(), totalTicks)
                        },
                        valueRange = 0f..totalTicks.toFloat(),
                        steps = (totalTicks * 2) - 1,
                    )

                    if (!isFullTank) {
                        Text("เกจหลังเติม: $ticksAfter/$totalTicks ขีด", style = MaterialTheme.typography.labelLarge)
                        Slider(
                            value = ticksAfter.toFloat(),
                            onValueChange = {
                                ticksAfter = FuelConsumptionEngine.snapTicks(it.toDouble(), totalTicks)
                            },
                            valueRange = 0f..totalTicks.toFloat(),
                            steps = (totalTicks * 2) - 1,
                        )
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
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (computedUnits > 0.0) {
                                "บันทึกเติมน้ำมัน ฿${formatCurrencyComma(enteredAmount)} (${formatMoney2Dec(computedUnits)} $unitLabel)"
                            } else {
                                "บันทึกเติมน้ำมัน"
                            }
                        )
                    }
                }
            }
        }

        item {
            Text("Fuel History (${state.fuelLogs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }

        items(state.fuelLogs) { log ->
            val calc = state.fuelCalculations[log.id]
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
                    Text(
                        text = "ODO ${"%,.1f".format(log.odometerKm)} km • ${formatMoney2Dec(log.litersOrKwh)} $unitLabel @ ฿${formatMoney2Dec(log.pricePerUnit)} • ขีด ${log.ticksBefore ?: "-"} -> ${log.ticksAfter ?: "-"}",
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
    }
}

@SuppressLint("MissingPermission")
private suspend fun resolveFuelGpsLocation(context: Context): Location? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null

    val fused = withTimeoutOrNull(4500L) {
        suspendCancellableCoroutine<Location?> { cont ->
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
    }
    if (fused != null) return fused

    return runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@runCatching null
        lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
    }.getOrNull()
}
