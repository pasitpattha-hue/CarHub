package com.carhub.app.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.ScheduleForecast
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.viewmodel.CarHubUiState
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
    onLogTollOrWash: (TollOtherCategory, String, Double, String, String) -> Unit,
    onDeleteSchedule: (scheduleId: String, title: String) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf<MaintenanceCategory?>(null) }
    var activeModalForecast by remember { mutableStateOf<ScheduleForecast?>(null) }
    var deletingForecast by remember { mutableStateOf<ScheduleForecast?>(null) }
    var showTollModal by remember { mutableStateOf(false) }

    val filtered = if (selectedCategory == null) {
        state.forecasts
    } else {
        state.forecasts.filter { it.schedule.category == selectedCategory }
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
                label = { Text("All (${state.forecasts.size})") },
            )
            MaintenanceCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.name) },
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
                        Text("${sch.title} (${sch.titleTh})", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Trigger: ${forecast.triggerReason} • Est. ฿${formatCurrencyComma(forecast.estimatedCost)} (${forecast.confidence.wireValue})",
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
                        if (rem < 0) "Overdue ${-rem.toInt()} km" else "${rem.toInt()} km left"
                    } ?: ""
                } else {
                    ""
                }
                val daysLabel = forecast.remainingDays?.let { d ->
                    if (d < 0) "Overdue ${-d}d" else "${d}d left"
                } ?: ""
                val psiLabel = if (sch.frontPsiTarget != null) " • PSI ${sch.frontPsiTarget.toInt()}/${sch.rearPsiTarget?.toInt()}" else ""
                Text(
                    text = listOf(kmLabel, daysLabel).filter { it.isNotBlank() }.joinToString(" • ") + psiLabel,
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

    if (windowSpec.isTwoPane) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1.15f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { CategoryChipsRow() }
                items(filtered, key = { it.schedule.id }) { forecast ->
                    ScheduleForecastCard(forecast = forecast)
                }
            }
            LazyColumn(
                modifier = Modifier.weight(0.85f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Button(
                        onClick = { showTollModal = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("+ ทางด่วน / ล้างรถ / ค่าปรับ / ที่จอด", fontWeight = FontWeight.Bold)
                    }
                }
                item {
                    Text(
                        text = "Recent Maintenance & Tolls (${state.maintenanceLogs.size + state.tollsOther.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(state.maintenanceLogs.take(10)) { log ->
                    MaintenanceHistoryCard(log = log)
                }
                items(state.tollsOther.take(10)) { toll ->
                    TollOtherHistoryCard(toll = toll)
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { CategoryChipsRow() }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showTollModal = true },
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("+ Toll / Wash / Fine")
                    }
                }
            }
            items(filtered, key = { it.schedule.id }) { forecast ->
                ScheduleForecastCard(forecast = forecast)
            }
            item {
                Text("Recent Maintenance & Tolls (${state.maintenanceLogs.size + state.tollsOther.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(state.maintenanceLogs.take(10)) { log ->
                MaintenanceHistoryCard(log = log)
            }
        }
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

    if (showTollModal) {
        TollWashDialog(
            onDismiss = { showTollModal = false },
            onSave = { cat, title, amt, date, note ->
                onLogTollOrWash(cat, title, amt, date, note)
                showTollModal = false
            },
        )
    }

    deletingForecast?.let { target ->
        val sch = target.schedule
        val isCarLoan = sch.itemKey == "car_loan"
        AlertDialog(
            onDismissRequest = { deletingForecast = null },
            title = {
                Text(if (isCarLoan) "ลบรายการค่างวดรถ?" else "ลบรายการแจ้งเตือนซ่อมบำรุง?")
            },
            text = {
                Text(
                    if (isCarLoan) {
                        "ยืนยันลบ \"${sch.titleTh}\" (เช่น ผ่อนหมดแล้ว) ออกจากการแจ้งเตือนและคาดการณ์งบประมาณ?"
                    } else {
                        "ยืนยันลบ \"${sch.title} (${sch.titleTh})\" ออกจากการแจ้งเตือน?"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSchedule(sch.id, sch.titleTh)
                        deletingForecast = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ยืนยันลบ")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingForecast = null }) { Text("ยกเลิก") }
            },
        )
    }
}

@Composable
private fun MaintenanceHistoryCard(log: com.carhub.app.data.local.MaintenanceLogEntity) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${log.date} • ${log.title}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("฿${formatCurrencyComma(log.totalCost)}", fontWeight = FontWeight.Bold)
            }
            Text(
                text = "Parts: ฿${formatCurrencyComma(log.partsCost)}${if (log.partsPreBought) " (Pre-bought)" else ""} • Labor: ฿${formatCurrencyComma(log.laborCost)} • ODO ${log.odometerKm}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun TollOtherHistoryCard(toll: com.carhub.app.data.local.TollsOtherEntity) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${toll.date} • ${toll.title}", fontWeight = FontWeight.SemiBold)
                Text("${toll.category.name}${if (toll.note.isNotBlank()) " • ${toll.note}" else ""}", style = MaterialTheme.typography.bodySmall)
            }
            Text("฿${formatCurrencyComma(toll.amount)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SplitMaintenanceDialog(
    forecast: ScheduleForecast,
    liveOdoKm: Double,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Double, Boolean, String, String, String) -> Unit,
) {
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var odo by remember { mutableStateOf(liveOdoKm.toString()) }
    var parts by remember { mutableStateOf(formatMoney2Dec(forecast.estimatedCost)) }
    var labor by remember { mutableStateOf("0.00") }
    var preBought by remember { mutableStateOf(false) }
    var preBoughtRef by remember { mutableStateOf("") }
    var workshop by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log ${forecast.schedule.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Date") }, singleLine = true)
                OutlinedTextField(value = odo, onValueChange = { odo = it }, label = { Text("ODO (km)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = parts, onValueChange = { parts = it }, label = { Text("Parts ฿") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = labor, onValueChange = { labor = it }, label = { Text("Labor ฿") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Parts already pre-bought (avoid double-count)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = preBought, onCheckedChange = { preBought = it })
                }
                if (preBought) {
                    OutlinedTextField(value = preBoughtRef, onValueChange = { preBoughtRef = it }, label = { Text("Existing Parts Tx Ref ID") }, singleLine = true)
                }
                OutlinedTextField(value = workshop, onValueChange = { workshop = it }, label = { Text("Workshop / Provider") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Notes") }, singleLine = true)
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
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun TollWashDialog(
    onDismiss: () -> Unit,
    onSave: (TollOtherCategory, String, Double, String, String) -> Unit,
) {
    var category by remember { mutableStateOf(TollOtherCategory.EASY_PASS) }
    var title by remember { mutableStateOf("Easy Pass / M-Flow") }
    var amount by remember { mutableStateOf("300.00") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Toll / Wash / Parking") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TollOtherCategory.entries.forEach { cat ->
                        FilterChip(selected = category == cat, onClick = { category = cat; title = cat.name }, label = { Text(cat.name) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Amount (฿)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Date") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(category, title, amount.toDoubleOrNull() ?: 0.0, date, note) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
