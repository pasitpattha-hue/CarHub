package com.carhub.app.ui.screens

import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.ui.viewmodel.CarHubUiState

@Composable
fun SettingsScreen(
    state: CarHubUiState,
    onSelectYear: (Int) -> Unit,
    onRolloverYear: (Int) -> Unit,
    onAddVehicle: (String, String, String, VehicleFuelMode, Double, Double, Int, String, String, ObdConnectionType, String) -> Unit,
    onAddGeofence: (String, GeofenceLabelType, Double, Double, Double) -> Unit,
    onPreviewFuelioCsv: (String) -> Unit,
    onApplyFuelioImport: () -> Unit,
    onCancelFuelioImport: () -> Unit,
    onExportDriveSyncJson: () -> Unit,
) {
    val context = LocalContext.current
    var showAddVehicle by remember { mutableStateOf(false) }
    var showAddGeofence by remember { mutableStateOf(false) }

    val csvPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                onPreviewFuelioCsv(text)
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Year Switcher & Yearly Rollover (YYYY_CarHub)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.availableYears.forEach { yr ->
                            FilterChip(
                                selected = state.activeYear == yr,
                                onClick = { onSelectYear(yr) },
                                label = { Text("${yr}_CarHub") },
                            )
                        }
                    }
                    Button(onClick = { onRolloverYear(state.activeYear + 1) }) {
                        Text("1-Click Rollover -> ${state.activeYear + 1}_CarHub")
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("One-Click Fuelio CSV Importer & Drive Sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Parses all 7 Fuelio CSV sections, strips 2011-01-01, deduplicates costs, flags ODO anomalies before applying.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { csvPickerLauncher.launch(arrayOf("text/*", "application/csv", "*/*")) }, modifier = Modifier.weight(1f)) {
                            Text("Pick Fuelio CSV")
                        }
                        OutlinedButton(onClick = onExportDriveSyncJson, modifier = Modifier.weight(1f)) {
                            Text("Export 12-Tab JSON")
                        }
                    }
                    state.lastDriveExportJson?.let { json ->
                        Text(
                            text = "Latest ${state.activeYear}_CarHub Export (${json.lines().size} lines):\n${json.take(450)}...",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Vehicles & BT/OBD Binding (${state.vehicles.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = { showAddVehicle = true }) { Text("+ Vehicle") }
            }
        }

        items(state.vehicles, key = { it.id }) { v ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${v.name} (${v.plateNumber})", fontWeight = FontWeight.Bold)
                    Text("${v.makeModel} • ${v.fuelMode.name} • Tank ${v.tankCapacityLiters}L (${v.gaugeTotalTicks} ticks)", style = MaterialTheme.typography.bodySmall)
                    Text("Stereo BT: ${v.btStereoName.ifBlank { "-" }} (${v.btStereoMac.ifBlank { "-" }}) • OBD: ${v.obdConnectionType.name} ${v.obdAddress}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Home / Work Geofences (${state.geofences.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = { showAddGeofence = true }) { Text("+ Geofence") }
            }
        }

        items(state.geofences, key = { it.id }) { g ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${g.name} [${g.labelType.name}]", fontWeight = FontWeight.Bold)
                    Text("Center: ${g.lat}, ${g.lng} • Radius ${g.radiusMeters.toInt()}m • Suppress Parking Alert: ${g.suppressParkingNotification}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    state.pendingFuelioImport?.let { preview ->
        AlertDialog(
            onDismissRequest = onCancelFuelioImport,
            title = { Text("Fuelio CSV Import Review") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Sections: ${preview.sectionsParsed.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    Text("Active ${preview.activeYear}: ${preview.activeFuelLogs.size} fuel, ${preview.activeMaintenanceLogs.size} maint, ${preview.activeTollsOther.size} tolls")
                    Text("Archive (<${preview.activeYear}): ${preview.archiveFuelLogs.size} fuel, ${preview.archiveMaintenanceLogs.size} maint")
                    Text("Cleaned: ${preview.deduplicatedCostCount} duplicates, ${preview.mergedReminderCount} reminders, ${preview.stripped2011DatesCount} 2011-01-01 dates")
                    if (preview.anomalies.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Anomalies Flagged (${preview.anomalies.size}):", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        preview.anomalies.take(4).forEach { a ->
                            Text("• Row ${a.rowNumber} (${a.date}): ${a.reason}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = onApplyFuelioImport) { Text("Apply Import") } },
            dismissButton = { TextButton(onClick = onCancelFuelioImport) { Text("Cancel") } },
        )
    }

    if (showAddVehicle) {
        AddVehicleDialog(
            onDismiss = { showAddVehicle = false },
            onSave = { name, plate, model, mode, odo, tank, ticks, btName, btMac, obdType, obdAddr ->
                onAddVehicle(name, plate, model, mode, odo, tank, ticks, btName, btMac, obdType, obdAddr)
                showAddVehicle = false
            },
        )
    }

    if (showAddGeofence) {
        AddGeofenceDialog(
            onDismiss = { showAddGeofence = false },
            onSave = { name, type, lat, lng, radius ->
                onAddGeofence(name, type, lat, lng, radius)
                showAddGeofence = false
            },
        )
    }
}

@Composable
private fun AddVehicleDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, VehicleFuelMode, Double, Double, Int, String, String, ObdConnectionType, String) -> Unit,
) {
    var name by remember { mutableStateOf("My Vehicle") }
    var plate by remember { mutableStateOf("กข 9999 (Demo)") }
    var model by remember { mutableStateOf("Compact SUV") }
    var fuelMode by remember { mutableStateOf(VehicleFuelMode.GASOLINE) }
    var odo by remember { mutableStateOf("10000") }
    var tank by remember { mutableStateOf("45") }
    var ticks by remember { mutableStateOf("10") }
    var btName by remember { mutableStateOf("CarAudio") }
    var btMac by remember { mutableStateOf("") }
    var obdType by remember { mutableStateOf(ObdConnectionType.BLUETOOTH_SPP) }
    var obdAddr by remember { mutableStateOf("192.168.0.10:35000") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Vehicle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = plate, onValueChange = { plate = it }, label = { Text("Plate") }, singleLine = true)
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Make & Model") }, singleLine = true)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleFuelMode.entries.forEach { m ->
                        FilterChip(selected = fuelMode == m, onClick = { fuelMode = m }, label = { Text(m.name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = odo, onValueChange = { odo = it }, label = { Text("ODO") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = tank, onValueChange = { tank = it }, label = { Text("Tank/kWh") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = ticks, onValueChange = { ticks = it }, label = { Text("Ticks") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), singleLine = true)
                }
                OutlinedTextField(value = btName, onValueChange = { btName = it }, label = { Text("Car Stereo BT Name") }, singleLine = true)
                OutlinedTextField(value = btMac, onValueChange = { btMac = it }, label = { Text("Car Stereo BT MAC") }, singleLine = true)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ObdConnectionType.entries.forEach { t ->
                        FilterChip(selected = obdType == t, onClick = { obdType = t }, label = { Text(t.name) })
                    }
                }
                OutlinedTextField(value = obdAddr, onValueChange = { obdAddr = it }, label = { Text("OBD MAC or IP:Port") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    name, plate, model, fuelMode,
                    odo.toDoubleOrNull() ?: 0.0,
                    tank.toDoubleOrNull() ?: 45.0,
                    ticks.toIntOrNull() ?: 10,
                    btName, btMac, obdType, obdAddr,
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddGeofenceDialog(
    onDismiss: () -> Unit,
    onSave: (String, GeofenceLabelType, Double, Double, Double) -> Unit,
) {
    var name by remember { mutableStateOf("Home") }
    var type by remember { mutableStateOf(GeofenceLabelType.HOME) }
    var lat by remember { mutableStateOf("13.7563") }
    var lng by remember { mutableStateOf("100.5018") }
    var radius by remember { mutableStateOf("150") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Geofence") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GeofenceLabelType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t; name = t.name }, label = { Text(t.name) })
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = lat, onValueChange = { lat = it }, label = { Text("Latitude") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(value = lng, onValueChange = { lng = it }, label = { Text("Longitude") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(value = radius, onValueChange = { radius = it }, label = { Text("Radius (m)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(name, type, lat.toDoubleOrNull() ?: 13.7563, lng.toDoubleOrNull() ?: 100.5018, radius.toDoubleOrNull() ?: 150.0)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
