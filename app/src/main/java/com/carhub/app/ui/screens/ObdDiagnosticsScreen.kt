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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.launch

@Composable
fun ObdDiagnosticsScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    onPollObd: (MockObdAdapter.MockScenario?) -> Unit,
    onScanDtcs: () -> Unit,
    onRequestClearDtc: () -> Unit,
    onConfirmClearDtc: (String) -> Unit,
    onCancelClearDtc: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snap = state.liveObdSnapshot
    val latestDb = state.obdTelemetry.firstOrNull()
    val vehicle = state.activeVehicle

    var geminiTopic by remember { mutableStateOf("") }
    var geminiResult by remember { mutableStateOf<String?>(null) }
    var geminiError by remember { mutableStateOf<String?>(null) }
    var isAskingGemini by remember { mutableStateOf(false) }

    fun runGeminiDiagnosis(topic: String) {
        val cleanTopic = topic.trim()
        if (cleanTopic.isBlank() || isAskingGemini) return
        geminiTopic = cleanTopic
        isAskingGemini = true
        geminiError = null
        val vehicleLabel = vehicle?.let { "${it.name} (${it.makeModel})" } ?: "รถยนต์ทั่วไป"
        scope.launch {
            val res = CarHubGeminiService.explainObdFaultOrMaintenance(
                context = context,
                vehicleLabel = vehicleLabel,
                odoKm = state.liveEstimatedOdoKm,
                dtcOrTopic = cleanTopic,
            )
            isAskingGemini = false
            res.onSuccess { text ->
                geminiResult = text
            }.onFailure { err ->
                geminiError = err.message ?: "ไม่สามารถเรียก Gemini AI ได้"
            }
        }
    }

    @Composable
    fun ObdControlCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("OBD-II Adapter & Live PID Scanner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Mode: ${vehicle?.obdConnectionType?.name ?: "MOCK"} • Target: ${vehicle?.obdAddress?.ifBlank { "MOCK-ELM327" } ?: "MOCK-ELM327"}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onPollObd(null) },
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("ดึงค่า OBD จริง / ล่าสุด", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onPollObd(MockObdAdapter.MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT) },
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Text("ทดสอบ Fault Alert")
                    }
                }
                OutlinedButton(
                    onClick = onScanDtcs,
                    modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                ) {
                    Text("Scan Mode 03 (Confirmed) & Mode 07 (Pending) DTCs")
                }
            }
        }
    }

    @Composable
    fun ObdTelemetryClusterCard() {
        val rpm = snap?.rpm ?: latestDb?.rpm ?: 0.0
        val speed = snap?.speedKmh ?: latestDb?.speedKmh ?: 0.0
        val coolant = snap?.coolantTempC ?: latestDb?.coolantTempC ?: 0.0
        val batt = snap?.batteryVoltage ?: latestDb?.batteryVoltage ?: 0.0
        val fuelPct = snap?.fuelLevelPercent ?: latestDb?.fuelLevelPercent
        val fuelTicks = snap?.fuelTicks ?: latestDb?.fuelTicks
        val load = snap?.engineLoadPercent ?: latestDb?.engineLoadPercent ?: 0.0
        val stft = snap?.shortTermFuelTrim ?: latestDb?.shortTermFuelTrim ?: 0.0
        val ltft = snap?.longTermFuelTrim ?: latestDb?.longTermFuelTrim ?: 0.0
        val maf = snap?.mafGramsPerSec ?: latestDb?.mafGramsPerSec ?: 0.0
        val obdOdo = snap?.obdOdometerKm ?: latestDb?.obdOdometerKm

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Live Instrument Gauges (PIDs 0100-01A6)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ObdGaugeTile(
                        title = "RPM (010C)",
                        valueText = "${rpm.toInt()}",
                        progress = (rpm / 7000.0).toFloat().coerceIn(0f, 1f),
                        isWarning = rpm >= 5000.0,
                        isCritical = rpm >= 6200.0,
                        modifier = Modifier.weight(1f),
                    )
                    ObdGaugeTile(
                        title = "Speed (010D)",
                        valueText = "${speed.toInt()} km/h",
                        progress = (speed / 180.0).toFloat().coerceIn(0f, 1f),
                        isWarning = speed >= 120.0,
                        isCritical = speed >= 150.0,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ObdGaugeTile(
                        title = "Coolant (0105)",
                        valueText = "${coolant.toInt()}°C",
                        progress = ((coolant - 40.0) / 90.0).toFloat().coerceIn(0f, 1f),
                        isWarning = coolant >= 105.0 && coolant < 112.0,
                        isCritical = coolant >= 112.0,
                        modifier = Modifier.weight(1f),
                    )
                    ObdGaugeTile(
                        title = "Battery / Alt (0142)",
                        valueText = "${formatMoney2Dec(batt)} V",
                        progress = ((batt - 10.0) / 5.5).toFloat().coerceIn(0f, 1f),
                        isWarning = rpm < 300.0 && batt in 1.0..12.09,
                        isCritical = rpm >= 500.0 && (batt < 13.4 || batt > 14.8),
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ObdTelemetryCell(
                        "Fuel (012F)",
                        fuelPct?.let { "${formatMoney2Dec(it)}% ($fuelTicks ticks)" } ?: "-",
                        modifier = Modifier.weight(1f),
                    )
                    ObdTelemetryCell("Load (0104)", "${formatMoney2Dec(load)}%", modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ObdTelemetryCell("STFT / LTFT", "${formatMoney2Dec(stft)}% / ${formatMoney2Dec(ltft)}%", modifier = Modifier.weight(1f))
                    ObdTelemetryCell("MAF (0110)", "${formatMoney2Dec(maf)} g/s", modifier = Modifier.weight(1f))
                }
                Text("OBD ODO (01A6): ${obdOdo?.let { "${"%,.1f".format(it)} km" } ?: "Not reported"}", style = MaterialTheme.typography.bodySmall)
                snap?.let {
                    Text("Supported PIDs (${it.supportedPids.size}): ${it.supportedPids.take(10).joinToString(", ")}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    @Composable
    fun GeminiAdvisorCard() {
        val activeDtcs = state.dtcLogs.filter { !it.isCleared }
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Gemini AI วิเคราะห์อาการ & ประเมินงบซ่อม", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    activeDtcs.take(3).forEach { dtc ->
                        FilterChip(
                            selected = geminiTopic == dtc.code,
                            onClick = { runGeminiDiagnosis("${dtc.code} (${dtc.descriptionEn})") },
                            label = { Text("วิเคราะห์ ${dtc.code}") },
                        )
                    }
                    listOf(
                        "ไฟรูปเครื่องโชว์ควรเช็กอะไร",
                        "อุณหภูมิน้ำหล่อเย็นขึ้นสูง",
                        "แบตเตอรี่/ไดชาร์จไฟตก",
                        "วางแผนเช็กระยะรอบถัดไป",
                    ).forEach { topic ->
                        FilterChip(
                            selected = geminiTopic == topic,
                            onClick = { runGeminiDiagnosis(topic) },
                            label = { Text(topic) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = geminiTopic,
                        onValueChange = { geminiTopic = it },
                        label = { Text("พิมพ์โค้ด DTC หรืออาการรถ") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        enabled = geminiTopic.isNotBlank() && !isAskingGemini,
                        onClick = { runGeminiDiagnosis(geminiTopic) },
                        modifier = Modifier.heightIn(min = 52.dp),
                    ) {
                        if (isAskingGemini) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("วิเคราะห์", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                geminiError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                geminiResult?.let { answer ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = answer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    val alerts = snap?.alerts.orEmpty()

    if (windowSpec.isTwoPane) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1.08f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { ObdControlCard() }
                item { ObdTelemetryClusterCard() }
            }
            LazyColumn(
                modifier = Modifier.weight(0.92f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (alerts.isNotEmpty()) {
                    item { ObdHealthAlertsCard(alerts = alerts) }
                }
                item { GeminiAdvisorCard() }
                item { DtcHeaderRow(state = state, onRequestClearDtc = onRequestClearDtc) }
                items(state.dtcLogs, key = { it.id }) { dtc ->
                    DtcItemCard(dtc = dtc, onAnalyzeWithAi = { runGeminiDiagnosis("${dtc.code} (${dtc.descriptionEn})") })
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { ObdControlCard() }
            if (alerts.isNotEmpty()) {
                item { ObdHealthAlertsCard(alerts = alerts) }
            }
            item { ObdTelemetryClusterCard() }
            item { GeminiAdvisorCard() }
            item { DtcHeaderRow(state = state, onRequestClearDtc = onRequestClearDtc) }
            items(state.dtcLogs, key = { it.id }) { dtc ->
                DtcItemCard(dtc = dtc, onAnalyzeWithAi = { runGeminiDiagnosis("${dtc.code} (${dtc.descriptionEn})") })
            }
        }
    }

    state.pendingDtcClearToken?.let { clearToken ->
        var entered by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onCancelClearDtc,
            title = { Text("2-Step Mode 04 DTC Clear") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Clearing DTCs resets MIL/Check Engine readiness monitors. Enter confirmation code '${clearToken.token}' to send Mode 04.")
                    OutlinedTextField(
                        value = entered,
                        onValueChange = { entered = it },
                        label = { Text("Confirmation Token (${clearToken.token})") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { onConfirmClearDtc(entered) }) { Text("Confirm Clear (04)") }
            },
            dismissButton = { TextButton(onClick = onCancelClearDtc) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ObdGaugeTile(
    title: String,
    valueText: String,
    progress: Float,
    isWarning: Boolean,
    isCritical: Boolean,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        isCritical -> MaterialTheme.colorScheme.errorContainer
        isWarning -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val barColor = when {
        isCritical -> MaterialTheme.colorScheme.error
        isWarning -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            LinearProgressIndicator(
                progress = { progress },
                color = barColor,
                modifier = Modifier.fillMaxWidth().height(7.dp),
            )
        }
    }
}

@Composable
private fun ObdHealthAlertsCard(alerts: List<com.carhub.app.domain.ObdHealthAlert>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Active OBD Health Alerts", fontWeight = FontWeight.Bold)
            alerts.forEach { alert ->
                Text("• [${alert.severity.name}] ${alert.message}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun DtcHeaderRow(
    state: CarHubUiState,
    onRequestClearDtc: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("DTC Diagnostic Codes (${state.dtcLogs.count { !it.isCleared }} active)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (state.dtcLogs.any { !it.isCleared }) {
            TextButton(
                onClick = onRequestClearDtc,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text("Mode 04 Clear")
            }
        }
    }
}

@Composable
private fun DtcItemCard(
    dtc: com.carhub.app.data.local.DtcLogEntity,
    onAnalyzeWithAi: () -> Unit,
) {
    val cardColors = when {
        dtc.isCleared -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        dtc.severity == ObdAlertSeverity.CRITICAL -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        else -> CardDefaults.cardColors()
    }
    Card(colors = cardColors, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${dtc.code} • ${dtc.modeType}", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!dtc.isCleared) {
                        TextButton(onClick = onAnalyzeWithAi) {
                            Text("ถาม AI")
                        }
                    }
                    Text(if (dtc.isCleared) "CLEARED" else dtc.severity.name, style = MaterialTheme.typography.labelSmall)
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(dtc.descriptionEn, style = MaterialTheme.typography.bodySmall)
            Text(dtc.descriptionTh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ObdTelemetryCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
