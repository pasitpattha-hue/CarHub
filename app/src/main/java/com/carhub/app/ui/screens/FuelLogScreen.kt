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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.FuelConsumptionEngine
import com.carhub.app.domain.OdoSanityGuard
import com.carhub.app.ui.viewmodel.CarHubUiState
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
fun FuelLogScreen(
    state: CarHubUiState,
    onReadObdFuelTicks: () -> Unit,
    onAddFuelLog: (
        date: String,
        odoKm: Double,
        liters: Double,
        pricePerUnit: Double,
        isFullTank: Boolean,
        ticksBefore: Double,
        ticksAfter: Double,
        station: String,
        grade: String,
    ) -> Unit,
) {
    val vehicle = state.activeVehicle
    val totalTicks = vehicle?.gaugeTotalTicks ?: 10
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var odoText by remember(vehicle?.id, state.liveEstimatedOdoKm) {
        mutableStateOf((state.liveEstimatedOdoKm).toString())
    }
    var litersText by remember { mutableStateOf("25.00") }
    var priceText by remember { mutableStateOf("36.50") }
    var stationText by remember { mutableStateOf("Demo Fuel Station") }
    var gradeText by remember(vehicle?.fuelMode) {
        mutableStateOf(if (vehicle?.fuelMode == VehicleFuelMode.EV) "DC Fast kWh" else "Gasohol 95")
    }
    var isFullTank by remember { mutableStateOf(true) }
    var ticksBefore by remember { mutableDoubleStateOf(3.0) }
    var ticksAfter by remember { mutableDoubleStateOf(totalTicks.toDouble()) }

    // Sync ticksBefore if OBD snapshot was just polled
    val obdTicks = state.liveObdSnapshot?.fuelTicks
    val enteredOdo = odoText.toDoubleOrNull() ?: 0.0
    val enteredLiters = litersText.toDoubleOrNull() ?: 0.0
    val enteredPrice = priceText.toDoubleOrNull() ?: 0.0
    val previewTotal = enteredLiters * enteredPrice
    val sanityPreview = if (vehicle != null && enteredOdo > 0.0) {
        OdoSanityGuard.validate(vehicle.lastConfirmedOdoKm, enteredOdo, vehicle.fuelMode)
    } else {
        emptyList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Log Refuel / EV Charge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = dateText,
                            onValueChange = { dateText = it },
                            label = { Text("Date") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = odoText,
                            onValueChange = { odoText = it },
                            label = { Text("Odometer (km)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = litersText,
                            onValueChange = { litersText = it },
                            label = { Text(if (vehicle?.fuelMode == VehicleFuelMode.EV) "Energy (kWh)" else "Liters") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = priceText,
                            onValueChange = { priceText = it },
                            label = { Text("฿ / Unit") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Full Tank / Full Charge", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = isFullTank, onCheckedChange = {
                            isFullTank = it
                            if (it) ticksAfter = totalTicks.toDouble()
                        })
                    }

                    // Interactive 0.5-step fuel gauge tick bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Gauge Before: ${ticksBefore}/${totalTicks} ticks",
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

                    Text("Gauge After: ${ticksAfter}/${totalTicks} ticks", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = ticksAfter.toFloat(),
                        onValueChange = {
                            ticksAfter = FuelConsumptionEngine.snapTicks(it.toDouble(), totalTicks)
                        },
                        valueRange = 0f..totalTicks.toFloat(),
                        steps = (totalTicks * 2) - 1,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = stationText,
                            onValueChange = { stationText = it },
                            label = { Text("Station") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = gradeText,
                            onValueChange = { gradeText = it },
                            label = { Text("Grade") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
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

                    Button(
                        onClick = {
                            onAddFuelLog(
                                dateText,
                                enteredOdo,
                                enteredLiters,
                                enteredPrice,
                                isFullTank,
                                ticksBefore,
                                ticksAfter,
                                stationText,
                                gradeText,
                            )
                        },
                        enabled = enteredOdo > 0.0 && enteredLiters > 0.0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Fuel Log (฿${formatMoney2Dec(previewTotal)})")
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
                        Text("${log.date} • ${log.fuelGrade}", fontWeight = FontWeight.Bold)
                        Text("฿${formatMoney2Dec(log.totalCost)}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "ODO ${"%,.1f".format(log.odometerKm)} km • ${formatMoney2Dec(log.litersOrKwh)} units • Ticks ${log.ticksBefore ?: "-"} -> ${log.ticksAfter ?: "-"}",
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
