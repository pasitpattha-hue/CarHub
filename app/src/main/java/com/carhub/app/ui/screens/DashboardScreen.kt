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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubUiState
import java.time.LocalDate

@Composable
fun DashboardScreen(
    state: CarHubUiState,
    onNavigate: (CarHubTab) -> Unit,
    onRolloverYear: (Int) -> Unit,
    onQuickWash: () -> Unit,
    onQuickSaveParking: () -> Unit,
) {
    val vehicle = state.activeVehicle
    val currentCalendarYear = LocalDate.now().year
    val nextRolloverYear = maxOf(state.activeYear + 1, currentCalendarYear)
    val showRolloverBanner = currentCalendarYear > state.activeYear

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showRolloverBanner) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Yearly Rollover (${state.activeYear}_CarHub -> ${nextRolloverYear}_CarHub)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "1-click carry over Vehicles (latest ODO), active Maintenance/PSI/Renewal schedules, Geofences & EmergencyDocs; starts fresh ${nextRolloverYear} logs.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { onRolloverYear(nextRolloverYear) }) {
                            Text("Rollover to ${nextRolloverYear}_CarHub")
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (vehicle == null) {
                        Text(
                            text = "ยังไม่มีรถยนต์ในระบบ",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "เพิ่มรถคันแรกและเลือก Bluetooth เครื่องเสียงรถเพื่อให้ CarHub จับทริปและบันทึกที่จอดอัตโนมัติ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(onClick = { onNavigate(CarHubTab.SETTINGS) }) {
                            Text("+ เพิ่มรถยนต์คันแรก (Setup)")
                        }
                    } else {
                        Text(
                            text = "${vehicle.name} • ${vehicle.plateNumber}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${vehicle.makeModel} (${vehicle.fuelMode.name})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            MetricTile(
                                label = "Live Est. ODO",
                                value = "${"%,.1f".format(state.liveEstimatedOdoKm)} km",
                                modifier = Modifier.weight(1f),
                            )
                            MetricTile(
                                label = if (vehicle.fuelMode == VehicleFuelMode.EV) "Avg km/kWh" else "Avg กม./ลิตร",
                                value = formatMoney2Dec(state.avgKmPerUnit),
                                modifier = Modifier.weight(1f),
                            )
                            MetricTile(
                                label = "Cost (฿/กม.)",
                                value = "฿${formatMoney2Dec(state.avgCostPerKm)}",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        item {
            Text("Quick Actions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { onNavigate(CarHubTab.FUEL) }, modifier = Modifier.weight(1f)) {
                    Text("+ Fuel", maxLines = 1)
                }
                FilledTonalButton(onClick = onQuickWash, modifier = Modifier.weight(1f)) {
                    Text("+ Wash", maxLines = 1)
                }
                OutlinedButton(onClick = onQuickSaveParking, modifier = Modifier.weight(1f)) {
                    Text("Park", maxLines = 1)
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "30-90 Day Budget Forecast (${state.upcomingObligations.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Total ฿${formatCurrencyComma(state.upcomingObligations.sumOf { it.estimatedAmount })}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        items(state.upcomingObligations.take(6)) { obl ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(obl.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        val daysText = obl.remainingDays?.let { d ->
                            if (d < 0) "Overdue ${-d}d" else "${d}d"
                        } ?: "-"
                        val kmText = obl.remainingKm?.let { k ->
                            if (k < 0) "Overdue ${-k.toInt()} km" else "${k.toInt()} km"
                        } ?: "-"
                        Text(
                            text = "Due ${obl.dueDate} • $kmText / $daysText (${obl.confidence})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "฿${formatCurrencyComma(obl.estimatedAmount)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("HUB_OUTBOX Sync Queue", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val pending = state.hubOutbox.count { it.status == "pending_review" }
                    Text(
                        text = "${state.hubOutbox.size} total events ($pending pending_review) • sourceApp: car_hub",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(end = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
