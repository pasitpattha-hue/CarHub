package com.carhub.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.ui.viewmodel.CarHubUiState

@Composable
fun ObdDiagnosticsScreen(
    state: CarHubUiState,
    onPollObd: (MockObdAdapter.MockScenario) -> Unit,
    onScanDtcs: () -> Unit,
    onRequestClearDtc: () -> Unit,
    onConfirmClearDtc: (String) -> Unit,
    onCancelClearDtc: () -> Unit,
) {
    val snap = state.liveObdSnapshot
    val latestDb = state.obdTelemetry.firstOrNull()
    val vehicle = state.activeVehicle

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OBD-II Adapter & Live PID Scanner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Mode: ${vehicle?.obdConnectionType?.name ?: "MOCK"} • Target: ${vehicle?.obdAddress?.ifBlank { "MOCK-ELM327" } ?: "MOCK-ELM327"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onPollObd(MockObdAdapter.MockScenario.NORMAL_CRUISE) }, modifier = Modifier.weight(1f)) {
                            Text("Poll Live / Mock")
                        }
                        OutlinedButton(onClick = { onPollObd(MockObdAdapter.MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT) }, modifier = Modifier.weight(1f)) {
                            Text("Test Fault Alert")
                        }
                    }
                    OutlinedButton(onClick = onScanDtcs, modifier = Modifier.fillMaxWidth()) {
                        Text("Scan Mode 03 (Confirmed) & Mode 07 (Pending) DTCs")
                    }
                }
            }
        }

        val alerts = snap?.alerts.orEmpty()
        if (alerts.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Active OBD Health Alerts", fontWeight = FontWeight.Bold)
                        alerts.forEach { alert ->
                            Text("• [${alert.severity.name}] ${alert.message}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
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
                    Text("Live Telemetry (PIDs 0100-01A6)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ObdTelemetryCell("RPM (010C)", "${rpm.toInt()}", modifier = Modifier.weight(1f))
                        ObdTelemetryCell("Speed (010D)", "${speed.toInt()} km/h", modifier = Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ObdTelemetryCell("Coolant (0105)", "${coolant.toInt()}°C", modifier = Modifier.weight(1f))
                        ObdTelemetryCell("Battery/Alt (0142)", "${formatMoney2Dec(batt)} V", modifier = Modifier.weight(1f))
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

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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

        items(state.dtcLogs, key = { it.id }) { dtc ->
            val cardColors = when {
                dtc.isCleared -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                dtc.severity == ObdAlertSeverity.CRITICAL -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                else -> CardDefaults.cardColors()
            }
            Card(colors = cardColors, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${dtc.code} • ${dtc.modeType}", fontWeight = FontWeight.Bold)
                        Text(if (dtc.isCleared) "CLEARED" else dtc.severity.name, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(dtc.descriptionEn, style = MaterialTheme.typography.bodySmall)
                    Text(dtc.descriptionTh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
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
