package com.carhub.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.ui.components.DrivingSummaryChartCard
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubUiState
import java.time.LocalDate

@Composable
fun DashboardScreen(
    state: CarHubUiState,
    onNavigate: (CarHubTab) -> Unit,
    onRolloverYear: (Int) -> Unit,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
    onQuickWash: () -> Unit,
    onQuickSaveParking: () -> Unit,
) {
    val vehicle = state.activeVehicle
    val currentCalendarYear = LocalDate.now().year
    val nextRolloverYear = maxOf(state.activeYear + 1, currentCalendarYear)
    val showRolloverBanner = currentCalendarYear > state.activeYear

    val urgentForecasts = state.forecasts.filter { it.isOverdue || it.isDueSoon }
    val hasOverdue = urgentForecasts.any { it.isOverdue }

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

        // 1. Live GPS / App Active Indicator
        item {
            LiveTrackingStatusBanner(
                state = state,
                hasVehicle = vehicle != null,
                onStartDriveTrip = onStartDriveTrip,
                onStopDriveTrip = onStopDriveTrip,
            )
        }

        // 2. Active Vehicle KPI Card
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

        // 3. Maintenance Due-Soon / Overdue Alert Banner
        if (urgentForecasts.isNotEmpty()) {
            item {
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
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            TextButton(onClick = { onNavigate(CarHubTab.MAINTENANCE) }) {
                                Text("ดูทั้งหมด")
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
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        // 4. Driving Summary & Chart Card (Avg Day / Week / Month)
        item {
            DrivingSummaryChartCard(summary = state.drivingSummary)
        }

        // 5. Quick Actions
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
                    val triggerNames = drive.activeTriggers.joinToString("+") {
                        when (it) {
                            TriggerSource.ANDROID_AUTO -> "AA"
                            TriggerSource.BT_STEREO -> "BT"
                            TriggerSource.OBD_AUTO -> "OBD"
                            TriggerSource.MANUAL -> "Manual"
                            TriggerSource.UNLOGGED_BUCKET -> "Auto"
                        }
                    }
                    Text(
                        text = when {
                            drive.isRecording -> "App ทำงานอยู่ • จับ GPS ($triggerNames)"
                            aaConnected -> "เชื่อมต่อ Android Auto อยู่ • พร้อมจับ GPS"
                            else -> "พร้อมทำงาน • รอจับ GPS อัตโนมัติ (BT / AA)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (drive.isRecording) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (drive.isRecording) {
                            val gpsFixStr = if (drive.lastLat != null) "ล็อกพิกัด GPS แล้ว" else "กำลังหาพิกัด GPS..."
                            "${formatMoney2Dec(drive.rawGpsKm)} km • $gpsFixStr"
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

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(end = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
