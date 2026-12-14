package com.carhub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.ScannedInsurancePolicy
import com.carhub.app.data.remote.ScannedMaintenanceItem
import com.carhub.app.data.remote.ScannedMaintenanceReceipt
import com.carhub.app.domain.ScheduleForecast
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.CarHubAnatomyCard
import com.carhub.app.ui.components.CarTouchNumpadDialog
import com.carhub.app.ui.components.NumpadPreset
import com.carhub.app.ui.components.ScannedPolicyReviewDialog
import com.carhub.app.ui.components.readMediaBytesForGemini
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun MaintenanceScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    onLogSplitMaintenance: (
        schedule: MaintenanceScheduleEntity?,
        category: MaintenanceCategory,
        itemKey: String,
        title: String,
        date: String,
        odoKm: Double,
        partsCost: Double,
        laborCost: Double,
        partsPreBought: Boolean,
        existingPartsTxRefId: String,
        workshop: String,
        note: String,
    ) -> Unit,
    onAddCustomMaintenance: (
        title: String,
        category: MaintenanceCategory,
        date: String,
        odoKm: Double,
        enableRecurrence: Boolean,
        intervalKm: Double?,
        intervalMonths: Int?,
        partsCost: Double,
        laborCost: Double,
        workshop: String,
        note: String,
        sendToMoneyExpense: Boolean,
    ) -> Unit,
    onSaveReceiptItems: (
        date: String,
        odoKm: Double,
        workshop: String,
        items: List<ScannedMaintenanceItem>,
        enableRecurrencePerItem: List<Boolean>,
        sendToMoneyExpense: Boolean,
    ) -> Unit,
    onSaveScannedPolicy: (ScannedInsurancePolicy, Boolean, Boolean) -> Unit,
    onDeleteSchedule: (scheduleId: String, title: String) -> Unit,
    onClearAllSchedules: () -> Unit,
    onDeleteMaintenanceLog: (logId: String, title: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedCategory by remember { mutableStateOf<MaintenanceCategory?>(null) }
    var activeModalForecast by remember { mutableStateOf<ScheduleForecast?>(null) }
    var deletingForecast by remember { mutableStateOf<ScheduleForecast?>(null) }
    var deletingLog by remember { mutableStateOf<MaintenanceLogEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    var isScanningAi by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var scannedReceipt by remember { mutableStateOf<ScannedMaintenanceReceipt?>(null) }
    var scannedPolicy by remember { mutableStateOf<ScannedInsurancePolicy?>(null) }

    val vehicleLabel = state.activeVehicle?.let { "${it.name} (${it.plateNumber})" } ?: "รถยนต์"

    val receiptPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isScanningAi = true
        scanError = null
        scope.launch {
            val media = withContext(Dispatchers.IO) { readMediaBytesForGemini(context, uri) }
            if (media == null) {
                isScanningAi = false
                scanError = "อ่านไฟล์รูปใบเสร็จไม่สำเร็จ"
                return@launch
            }
            val result = CarHubGeminiService.analyzeMaintenanceReceipt(
                context = context,
                imageBytes = media.first,
                mimeType = media.second,
                vehicleLabel = vehicleLabel,
                currentOdoKm = state.liveEstimatedOdoKm,
            )
            isScanningAi = false
            result.onSuccess { receipt ->
                if (receipt.items.isEmpty()) {
                    scanError = "ไม่พบรายการซ่อมบำรุงในรูปนี้ ลองถ่ายให้ชัดขึ้นหรือเพิ่มเองได้เลย"
                } else {
                    scannedReceipt = receipt
                }
            }.onFailure { err ->
                scanError = err.message ?: "สแกนใบเสร็จด้วย AI ไม่สำเร็จ"
            }
        }
    }

    val policyPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isScanningAi = true
        scanError = null
        scope.launch {
            val media = withContext(Dispatchers.IO) { readMediaBytesForGemini(context, uri) }
            if (media == null) {
                isScanningAi = false
                scanError = "รองรับเฉพาะไฟล์รูปภาพ หรือ PDF ขนาดไม่เกิน 12 MB"
                return@launch
            }
            val result = CarHubGeminiService.analyzeInsurancePolicy(
                context = context,
                fileBytes = media.first,
                mimeType = media.second,
                vehicleLabel = vehicleLabel,
            )
            isScanningAi = false
            result.onSuccess { scannedPolicy = it }
                .onFailure { scanError = it.message ?: "สแกนกรมธรรม์ด้วย AI ไม่สำเร็จ" }
        }
    }

    val filteredSchedules = if (selectedCategory == null) {
        state.forecasts
    } else {
        state.forecasts.filter { it.schedule.category == selectedCategory }
    }
    val filteredLogs = if (selectedCategory == null) {
        state.maintenanceLogs
    } else {
        state.maintenanceLogs.filter { it.category == selectedCategory }
    }

    @Composable
    fun ActionStripCard() {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ซ่อมบำรุง & ภาษี/ประกัน (ตั้งรอบเองทั้งหมด)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "แจ้งเตือนตามระยะ ODO หรือ เวลา (อย่างใดถึงก่อน) • ส่งยอดที่มีราคาเข้า Money Expense",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.schedules.isNotEmpty()) {
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "ล้างรายการแจ้งเตือนทั้งหมด",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { showAddDialog = true },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("เพิ่มชิ้นส่วน/ย้อนหลัง", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                scannedReceipt = ScannedMaintenanceReceipt(
                                    date = LocalDate.now().toString(),
                                    odoKm = state.liveEstimatedOdoKm,
                                    workshop = "",
                                    items = listOf(
                                        ScannedMaintenanceItem(
                                            title = "",
                                            category = MaintenanceCategory.PARTS_REPAIR,
                                            partsCost = 0.0,
                                            laborCost = 0.0,
                                            suggestedIntervalKm = null,
                                            suggestedIntervalMonths = null,
                                            note = "",
                                        )
                                    ),
                                )
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) {
                            Text("+ บิลอู่หลายชิ้น", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            enabled = !isScanningAi,
                            onClick = { receiptPickerLauncher.launch("image/*") },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                        ) {
                            if (isScanningAi) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("สแกนใบเสร็จ AI", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = !isScanningAi,
                            onClick = { policyPickerLauncher.launch(arrayOf("image/*", "application/pdf")) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                        ) {
                            Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("สแกนกรมธรรม์ AI", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }

                scanError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    @Composable
    fun CategoryChipsRow() {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("ทั้งหมด (${state.forecasts.size})") },
            )
            MaintenanceCategory.entries.forEach { cat ->
                val count = state.forecasts.count { it.schedule.category == cat }
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text("${cat.labelTh} ($count)") },
                )
            }
        }
    }

    @Composable
    fun ScheduleForecastCard(forecast: ScheduleForecast) {
        val sch = forecast.schedule
        val container = when {
            forecast.isOverdue -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            forecast.isDueSoon -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            else -> CardDefaults.cardColors()
        }
        Card(colors = container, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sch.titleTh.ifBlank { sch.title }, fontWeight = FontWeight.Bold)
                        val costSuffix = if (forecast.estimatedCost > 0.0) {
                            " • ล่าสุด ฿${formatCurrencyComma(forecast.estimatedCost)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "${sch.category.labelTh} • แจ้งเตือนจาก ${forecast.triggerReason}$costSuffix",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { activeModalForecast = forecast },
                            modifier = Modifier.heightIn(min = if (windowSpec.isAutomotiveSizing) 48.dp else 36.dp),
                        ) {
                            Text("บันทึกทำแล้ว")
                        }
                        IconButton(onClick = { deletingForecast = forecast }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "ลบรายการแจ้งเตือน",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                val kmLabel = if (sch.intervalKm != null && sch.intervalKm > 0.0) {
                    forecast.remainingKm?.let { rem ->
                        if (rem <= 0) "เลยกำหนด ${-rem.toInt()} กม." else "เหลือ ${rem.toInt()} กม."
                    } ?: ""
                } else {
                    ""
                }
                val daysLabel = forecast.remainingDays?.let { d ->
                    if (d <= 0) "เลยกำหนด ${-d} วัน" else "เหลือ $d วัน"
                } ?: ""
                Text(
                    text = listOf(kmLabel, daysLabel).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "ตั้งรอบแจ้งเตือนแล้ว" },
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { forecast.urgencyScore.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(if (windowSpec.isAutomotiveSizing) 8.dp else 4.dp),
                )
            }
        }
    }

    @Composable
    fun EmptySchedulesCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ยังไม่มีรายการรอบซ่อมบำรุง", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "กด \"+ เพิ่มรายการเอง\" เพื่อกรอกชิ้นส่วน 5 ขั้นตอน (เช่น Engine Coolant) หรือกด \"สแกนใบเสร็จ AI\" / \"สแกนกรมธรรม์ AI\" ได้เลย",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val totalVehicleSpentBaht = remember(state.fuelLogs, state.maintenanceLogs, state.tollsOther) {
        state.fuelLogs.sumOf { it.totalCost } +
            state.maintenanceLogs.sumOf { it.totalCost } +
            state.tollsOther.sumOf { it.amount }
    }

    if (windowSpec.isTwoPane) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1.15f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    CarHubAnatomyCard(
                        forecasts = state.forecasts,
                        maintenanceLogs = state.maintenanceLogs,
                        totalSpentThisVehicleBaht = totalVehicleSpentBaht,
                        onLogDoneForForecast = { activeModalForecast = it },
                    )
                }
                item { ActionStripCard() }
                item { CategoryChipsRow() }
                if (filteredSchedules.isEmpty()) {
                    item { EmptySchedulesCard() }
                } else {
                    items(filteredSchedules, key = { it.schedule.id }) { forecast ->
                        ScheduleForecastCard(forecast = forecast)
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.weight(0.85f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = "ประวัติซ่อมบำรุง & ค่าดูแลรถ (${filteredLogs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(filteredLogs.take(20), key = { it.id }) { log ->
                    MaintenanceHistoryCard(log = log, onDeleteClick = { deletingLog = log })
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 12.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { ActionStripCard() }
            item {
                CarHubAnatomyCard(
                    forecasts = state.forecasts,
                    maintenanceLogs = state.maintenanceLogs,
                    totalSpentThisVehicleBaht = totalVehicleSpentBaht,
                    onLogDoneForForecast = { activeModalForecast = it },
                )
            }
            item { CategoryChipsRow() }
            if (filteredSchedules.isEmpty()) {
                item { EmptySchedulesCard() }
            } else {
                items(filteredSchedules, key = { it.schedule.id }) { forecast ->
                    ScheduleForecastCard(forecast = forecast)
                }
            }
            item {
                Text(
                    text = "ประวัติซ่อมบำรุง & ค่าดูแลรถ (${filteredLogs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(filteredLogs.take(20), key = { it.id }) { log ->
                MaintenanceHistoryCard(log = log, onDeleteClick = { deletingLog = log })
            }
        }
    }

    if (showAddDialog) {
        AddCustomMaintenanceDialog(
            liveOdoKm = state.liveEstimatedOdoKm,
            onDismiss = { showAddDialog = false },
            onSave = { title, cat, date, odo, recur, intKm, intMonths, parts, labor, shop, note, sendToMoney ->
                onAddCustomMaintenance(title, cat, date, odo, recur, intKm, intMonths, parts, labor, shop, note, sendToMoney)
                showAddDialog = false
            },
        )
    }

    scannedReceipt?.let { receipt ->
        ScannedReceiptReviewDialog(
            receipt = receipt,
            defaultOdoKm = state.liveEstimatedOdoKm,
            onDismiss = { scannedReceipt = null },
            onConfirm = { date, odo, workshop, items, recurFlags, sendToMoney ->
                onSaveReceiptItems(date, odo, workshop, items, recurFlags, sendToMoney)
                scannedReceipt = null
            },
        )
    }

    scannedPolicy?.let { policy ->
        ScannedPolicyReviewDialog(
            initial = policy,
            onDismiss = { scannedPolicy = null },
            onSave = { edited, reminder, logExpense ->
                onSaveScannedPolicy(edited, reminder, logExpense)
                scannedPolicy = null
            },
        )
    }

    activeModalForecast?.let { forecast ->
        SplitMaintenanceDialog(
            forecast = forecast,
            liveOdoKm = state.liveEstimatedOdoKm,
            onDismiss = { activeModalForecast = null },
            onSave = { date, odo, parts, labor, preBought, partsRef, workshop, note ->
                onLogSplitMaintenance(
                    forecast.schedule,
                    forecast.schedule.category,
                    forecast.schedule.itemKey,
                    forecast.schedule.title,
                    date,
                    odo,
                    parts,
                    labor,
                    preBought,
                    partsRef,
                    workshop,
                    note,
                )
                activeModalForecast = null
            },
        )
    }

    deletingForecast?.let { target ->
        val sch = target.schedule
        AlertDialog(
            onDismissRequest = { deletingForecast = null },
            title = { Text("ลบรายการแจ้งเตือนซ่อมบำรุง?") },
            text = { Text("ยืนยันลบ \"${sch.titleTh.ifBlank { sch.title }}\" ออกจากการแจ้งเตือน?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSchedule(sch.id, sch.titleTh.ifBlank { sch.title })
                        deletingForecast = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ยืนยันลบ")
                }
            },
            dismissButton = { TextButton(onClick = { deletingForecast = null }) { Text("ยกเลิก") } },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("ล้างรายการรอบซ่อมบำรุงทั้งหมด?") },
            text = { Text("จะลบรายการแจ้งเตือน PM/ค่าดูแลที่ตั้งไว้ทั้งหมด (${state.schedules.size} รายการ) เพื่อเริ่มใส่เองใหม่ทั้งหมด ยืนยันไหมครับ?") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllSchedules()
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ล้างทั้งหมด")
                }
            },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("ยกเลิก") } },
        )
    }

    deletingLog?.let { targetLog ->
        AlertDialog(
            onDismissRequest = { deletingLog = null },
            title = { Text("ลบประวัติซ่อมบำรุง?") },
            text = { Text("ยืนยันลบ \"${targetLog.title}\" (${targetLog.date}) ออกจากประวัติและซิงค์คลาวด์?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteMaintenanceLog(targetLog.id, targetLog.title)
                        deletingLog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ยืนยันลบ")
                }
            },
            dismissButton = { TextButton(onClick = { deletingLog = null }) { Text("ยกเลิก") } },
        )
    }
}

@Composable
private fun MaintenanceHistoryCard(
    log: MaintenanceLogEntity,
    onDeleteClick: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${log.date} • ${log.title}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("฿${formatCurrencyComma(log.totalCost)}", fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "ลบประวัติซ่อมบำรุง",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            Text(
                text = "${log.category.labelTh} • อะไหล่ ฿${formatCurrencyComma(log.partsCost)} + ค่าแรง ฿${formatCurrencyComma(log.laborCost)} • ODO ${"%,.0f".format(log.odometerKm)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (log.workshopName.isNotBlank() || log.note.isNotBlank()) {
                Text(
                    text = listOf(log.workshopName, log.note).filter { it.isNotBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AddCustomMaintenanceDialog(
    liveOdoKm: Double,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        category: MaintenanceCategory,
        date: String,
        odoKm: Double,
        enableRecurrence: Boolean,
        intervalKm: Double?,
        intervalMonths: Int?,
        partsCost: Double,
        laborCost: Double,
        workshop: String,
        note: String,
        sendToMoneyExpense: Boolean,
    ) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(MaintenanceCategory.PM_SCHEDULED) }
    var odoText by remember { mutableStateOf(if (liveOdoKm > 0.0) liveOdoKm.toInt().toString() else "0") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var enableRecurrence by remember { mutableStateOf(true) }
    var intervalKmText by remember { mutableStateOf("10000") }
    var intervalMonthsText by remember { mutableStateOf("6") }
    var partsCostText by remember { mutableStateOf("") }
    var laborCostText by remember { mutableStateOf("") }
    var workshopText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var sendToMoneyExpense by remember { mutableStateOf(true) }
    var showOdoNumpad by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("เพิ่มรายการซ่อมบำรุง (5 ขั้นตอน)", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("1. ชิ้นส่วน / งานที่ทำ (เช่น Engine Coolant, ปีกนก, ล้างรถ)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("2. อยู่ในหมวดไหน", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MaintenanceCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = {
                                category = cat
                                when (cat) {
                                    MaintenanceCategory.PM_SCHEDULED -> {
                                        enableRecurrence = true
                                        if (intervalKmText.isBlank()) intervalKmText = "10000"
                                        if (intervalMonthsText.isBlank()) intervalMonthsText = "6"
                                    }
                                    MaintenanceCategory.PARTS_REPAIR -> enableRecurrence = false
                                    MaintenanceCategory.CARE_CLEANING -> enableRecurrence = false
                                    MaintenanceCategory.TAX_INSURANCE -> {
                                        enableRecurrence = true
                                        intervalKmText = ""
                                        intervalMonthsText = "12"
                                    }
                                }
                            },
                            label = { Text(cat.labelTh) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = odoText,
                        onValueChange = { odoText = it },
                        label = { Text("3. ODO ที่เปลี่ยน (กม.)") },
                        trailingIcon = {
                            IconButton(onClick = { showOdoNumpad = true }) {
                                Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลข")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("4. วันที่เปลี่ยน") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("5. ตั้งรอบแจ้งเตือน (Recurrence)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text("แจ้งเตือนเมื่อระยะ กม. หรือ เดือน อย่างใดถึงก่อน", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = enableRecurrence, onCheckedChange = { enableRecurrence = it })
                }

                if (enableRecurrence) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = intervalKmText,
                            onValueChange = { intervalKmText = it },
                            label = { Text("ทุกระยะ (กม.)") },
                            placeholder = { Text("10000") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = intervalMonthsText,
                            onValueChange = { intervalMonthsText = it },
                            label = { Text("ทุกกี่เดือน") },
                            placeholder = { Text("6") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Text("ค่าใช้จ่าย (ไม่บังคับ — ถ้ายอด > 0 ส่งให้ Money Expense เลือกบันทึก)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = partsCostText,
                        onValueChange = { partsCostText = it },
                        label = { Text("ค่าอะไหล่/บิล (฿)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = laborCostText,
                        onValueChange = { laborCostText = it },
                        label = { Text("ค่าแรง (฿)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = workshopText, onValueChange = { workshopText = it }, label = { Text("อู่ / ศูนย์") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = noteText, onValueChange = { noteText = it }, label = { Text("หมายเหตุ") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ส่งไป \"รอบันทึก\" ใน Money Expense", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text("ปิดสวิตช์นี้หากลงประวัติซ่อมย้อนหลังก่อนเริ่มใช้แอป (จะไม่ไปกวนบัญชีปัจจุบัน)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = sendToMoneyExpense, onCheckedChange = { sendToMoneyExpense = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        title.trim(),
                        category,
                        dateText.trim().ifBlank { LocalDate.now().toString() },
                        odoText.toDoubleOrNull() ?: liveOdoKm,
                        enableRecurrence,
                        intervalKmText.toDoubleOrNull(),
                        intervalMonthsText.toIntOrNull(),
                        partsCostText.toDoubleOrNull() ?: 0.0,
                        laborCostText.toDoubleOrNull() ?: 0.0,
                        workshopText.trim(),
                        noteText.trim(),
                        sendToMoneyExpense,
                    )
                },
            ) {
                Text(if (sendToMoneyExpense) "บันทึก & ส่งรอยืนยัน" else "บันทึกประวัติย้อนหลัง")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )

    if (showOdoNumpad) {
        CarTouchNumpadDialog(
            title = "ระบุเลขไมล์ ODO",
            initialValue = odoText,
            unitLabel = "km",
            isLandscapeWide = false,
            presets = listOf(
                NumpadPreset("-5", delta = -5.0),
                NumpadPreset("-1", delta = -1.0),
                NumpadPreset("+1", delta = 1.0),
                NumpadPreset("+5", delta = 5.0),
            ),
            confirmLabel = "ตกลง",
            onDismiss = { showOdoNumpad = false },
            onConfirm = { picked ->
                odoText = picked.toInt().toString()
                showOdoNumpad = false
            },
        )
    }
}

@Composable
private fun ScannedReceiptReviewDialog(
    receipt: ScannedMaintenanceReceipt,
    defaultOdoKm: Double,
    onDismiss: () -> Unit,
    onConfirm: (
        date: String,
        odoKm: Double,
        workshop: String,
        items: List<ScannedMaintenanceItem>,
        enableRecurrencePerItem: List<Boolean>,
        sendToMoneyExpense: Boolean,
    ) -> Unit,
) {
    var dateText by remember(receipt) { mutableStateOf(receipt.date) }
    var odoText by remember(receipt) { mutableStateOf((receipt.odoKm ?: defaultOdoKm).toInt().toString()) }
    var workshopText by remember(receipt) { mutableStateOf(receipt.workshop) }
    var sendToMoneyExpense by remember(receipt) { mutableStateOf(true) }

    val itemStates = remember(receipt) {
        mutableStateListOf<ScannedMaintenanceItem>().apply { addAll(receipt.items) }
    }
    val selectedFlags = remember(receipt) {
        mutableStateListOf<Boolean>().apply { repeat(receipt.items.size) { add(true) } }
    }
    val recurFlags = remember(receipt) {
        mutableStateListOf<Boolean>().apply {
            receipt.items.forEach { it ->
                add(it.suggestedIntervalKm != null || it.suggestedIntervalMonths != null || it.category == MaintenanceCategory.PM_SCHEDULED)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(6.dp))
                Text("ผลแยกใบเสร็จจาก AI (${receipt.items.size} รายการ)", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = dateText, onValueChange = { dateText = it }, label = { Text("วันที่") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = odoText, onValueChange = { odoText = it }, label = { Text("ODO (km)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = workshopText, onValueChange = { workshopText = it }, label = { Text("อู่ / ศูนย์ / ร้าน") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                itemStates.forEachIndexed { idx, item ->
                    val checked = selectedFlags.getOrElse(idx) { true }
                    val recurOn = recurFlags.getOrElse(idx) { false }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checked, onCheckedChange = { selectedFlags[idx] = it })
                                OutlinedTextField(
                                    value = item.title,
                                    onValueChange = { itemStates[idx] = item.copy(title = it) },
                                    label = { Text("รายการที่ ${idx + 1}") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MaintenanceCategory.entries.forEach { cat ->
                                    FilterChip(
                                        selected = item.category == cat,
                                        onClick = { itemStates[idx] = item.copy(category = cat) },
                                        label = { Text(cat.labelTh) },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = item.partsCost.toString(),
                                    onValueChange = { itemStates[idx] = item.copy(partsCost = it.toDoubleOrNull() ?: 0.0) },
                                    label = { Text("อะไหล่ ฿") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = item.laborCost.toString(),
                                    onValueChange = { itemStates[idx] = item.copy(laborCost = it.toDoubleOrNull() ?: 0.0) },
                                    label = { Text("ค่าแรง ฿") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "แจ้งเตือนรอบถัดไป (${item.suggestedIntervalKm?.toInt() ?: "-"} กม. / ${item.suggestedIntervalMonths ?: "-"} เดือน)",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(checked = recurOn, onCheckedChange = { recurFlags[idx] = it })
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        itemStates.add(
                            ScannedMaintenanceItem(
                                title = "",
                                category = MaintenanceCategory.PARTS_REPAIR,
                                partsCost = 0.0,
                                laborCost = 0.0,
                                suggestedIntervalKm = null,
                                suggestedIntervalMonths = null,
                                note = "",
                            )
                        )
                        selectedFlags.add(true)
                        recurFlags.add(false)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("+ เพิ่มรายการอะไหล่ในบิลเดียวกัน", fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ส่งไป \"รอบันทึก\" ใน Money Expense", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text("ปิดหากเป็นใบเสร็จเก่าที่ซ่อมไปนานแล้ว (ลงย้อนหลังเฉพาะใน CarHub)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = sendToMoneyExpense, onCheckedChange = { sendToMoneyExpense = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosenItems = mutableListOf<ScannedMaintenanceItem>()
                    val chosenRecur = mutableListOf<Boolean>()
                    itemStates.forEachIndexed { idx, it ->
                        if (selectedFlags.getOrElse(idx) { false } && it.title.isNotBlank()) {
                            chosenItems.add(it)
                            chosenRecur.add(recurFlags.getOrElse(idx) { false })
                        }
                    }
                    onConfirm(
                        dateText.trim().ifBlank { LocalDate.now().toString() },
                        odoText.toDoubleOrNull() ?: defaultOdoKm,
                        workshopText.trim(),
                        chosenItems,
                        chosenRecur,
                        sendToMoneyExpense,
                    )
                },
            ) {
                Text(if (sendToMoneyExpense) "บันทึกบิล (ส่งรอบันทึก MoneyHub)" else "บันทึกบิลย้อนหลัง")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )
}

@Composable
private fun SplitMaintenanceDialog(
    forecast: ScheduleForecast,
    liveOdoKm: Double,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Double, Boolean, String, String, String) -> Unit,
) {
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var odo by remember { mutableStateOf(liveOdoKm.toInt().toString()) }
    var parts by remember { mutableStateOf(formatMoney2Dec(forecast.estimatedCost)) }
    var labor by remember { mutableStateOf("0.00") }
    var preBought by remember { mutableStateOf(false) }
    var preBoughtRef by remember { mutableStateOf("") }
    var workshop by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("บันทึกทำแล้ว: ${forecast.schedule.titleTh.ifBlank { forecast.schedule.title }}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("วันที่ทำ (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(value = odo, onValueChange = { odo = it }, label = { Text("เลขไมล์ ODO (km)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = parts, onValueChange = { parts = it }, label = { Text("ค่าอะไหล่/บิล ฿") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = labor, onValueChange = { labor = it }, label = { Text("ค่าแรง ฿") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("ซื้ออะไหล่ไว้ล่วงหน้าแล้ว (ไม่ส่งยอดอะไหล่ซ้ำ)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = preBought, onCheckedChange = { preBought = it })
                }
                if (preBought) {
                    OutlinedTextField(value = preBoughtRef, onValueChange = { preBoughtRef = it }, label = { Text("Existing Parts Tx Ref ID") }, singleLine = true)
                }
                OutlinedTextField(value = workshop, onValueChange = { workshop = it }, label = { Text("อู่ / ศูนย์บริการ") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("หมายเหตุ") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    date,
                    odo.toDoubleOrNull() ?: liveOdoKm,
                    parts.toDoubleOrNull() ?: 0.0,
                    labor.toDoubleOrNull() ?: 0.0,
                    preBought,
                    preBoughtRef,
                    workshop,
                    note,
                )
            }) { Text("บันทึก & ส่งเข้า Money Expense") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )
}
