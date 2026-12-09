package com.carhub.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.ui.viewmodel.CarHubUiState

@Composable
fun TripsParkingScreen(
    state: CarHubUiState,
    onStartDriveTrip: () -> Unit,
    onStopDriveTrip: () -> Unit,
    onReconcileTrips: (Double) -> Unit,
    onSaveParking: (Double, Double, String, Int) -> Unit,
    onUpdateParkingDetails: (String, String, String, Int) -> Unit,
) {
    val context = LocalContext.current
    val activeParking = state.parkingLogs.firstOrNull { it.isActive } ?: state.parkingLogs.firstOrNull()

    var odoCheckpointText by remember(state.liveEstimatedOdoKm) { mutableStateOf(state.liveEstimatedOdoKm.toString()) }
    var pillarText by remember(activeParking?.id) { mutableStateOf(activeParking?.floorZonePillar.orEmpty()) }
    var timerText by remember(activeParking?.id) { mutableStateOf((activeParking?.timerMinutes ?: 120).toString()) }
    var latText by remember(activeParking?.id) { mutableStateOf((activeParking?.lat ?: 13.7465).toString()) }
    var lngText by remember(activeParking?.id) { mutableStateOf((activeParking?.lng ?: 100.5347).toString()) }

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

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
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
                            "Auto-Trip & Android Auto Control"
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
                            "กำลังบันทึกทริป ($triggerNames) • ${formatMoney2Dec(activeDrive.rawGpsKm)} km GPS"
                        } else {
                            "$aaLabel • พร้อมบันทึกทริปอัตโนมัติ (Bluetooth / Android Auto)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (activeDrive.isRecording) {
                        Button(
                            onClick = onStopDriveTrip,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("จบทริป & บันทึกที่จอด")
                        }
                    } else {
                        Button(
                            onClick = onStartDriveTrip,
                            enabled = state.activeVehicle != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("เริ่มบันทึกทริปตอนนี้")
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Parking Locator & Pillar Photo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (activeParking != null) {
                        Text(
                            text = "Spot: ${"%.5f".format(activeParking.lat)}, ${"%.5f".format(activeParking.lng)} • Trigger: ${activeParking.triggerSource.name}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (activeParking.localPhotoPath.isNotBlank()) {
                            Text("Pillar Photo Attached: ${activeParking.localPhotoPath.take(40)}...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                    OutlinedTextField(
                        value = pillarText,
                        onValueChange = { pillarText = it },
                        label = { Text("Floor / Zone / Pillar") },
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
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (activeParking != null) "Update Spot" else "Save Spot")
                        }
                        OutlinedButton(
                            onClick = { photoPickerLauncher.launch("image/*") },
                            enabled = activeParking != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Pillar Photo")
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
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("1-Tap Google Maps Walking Nav to Car")
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ODO Proportional Reconciliation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Last Confirmed: ${formatMoney2Dec(state.activeVehicle?.lastConfirmedOdoKm ?: 0.0)} km • Pending trips: ${state.tripLogs.count { !it.isReconciled }}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = odoCheckpointText,
                            onValueChange = { odoCheckpointText = it },
                            label = { Text("Confirmed Dashboard ODO") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        Button(onClick = {
                            odoCheckpointText.toDoubleOrNull()?.let(onReconcileTrips)
                        }) {
                            Text("Reconcile")
                        }
                    }
                }
            }
        }

        item {
            Text("Trip Logs: Raw GPS / OBD vs Adjusted ODO (${state.tripLogs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }

        items(state.tripLogs) { trip ->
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
                }
            }
        }
    }
}
