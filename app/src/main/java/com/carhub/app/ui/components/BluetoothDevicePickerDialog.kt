package com.carhub.app.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

enum class BluetoothPickerMode {
    CAR_STEREO,
    OBD_ADAPTER,
}

data class PairedBluetoothDeviceUi(
    val name: String,
    val macAddress: String,
    val categoryLabel: String,
    val priorityScore: Int,
)

sealed interface BluetoothLoadResult {
    data object PermissionRequired : BluetoothLoadResult
    data object BluetoothUnavailable : BluetoothLoadResult
    data object BluetoothDisabled : BluetoothLoadResult
    data class Success(val devices: List<PairedBluetoothDeviceUi>) : BluetoothLoadResult
}

private val CAR_STEREO_KEYWORDS = listOf(
    "finnix", "alpha", "xlink", "car", "audio", "honda", "toyota", "byd", "mazda", "nissan", "bmw", "benz",
    "ford", "isuzu", "mitsubishi", "suzuki", "mg", "ora", "haval", "atto", "dolphin",
    "seal", "handsfree", "hft", "multimedia", "sync", "mylink", "pioneer", "kenwood",
    "alpine", "jvc", "sony", "clarion", "android auto", "carplay", "bt",
)

private val OBD_KEYWORDS = listOf(
    "obd", "elm", "vlink", "v-link", "vgate", "konnwei", "veepeak", "carista",
    "bimmer", "nexas", "ble", "scan", "obdii", "obd2", "icar",
)

fun classifyAndSortPairedDevices(
    rawDevices: List<Triple<String, String, Int>>,
    mode: BluetoothPickerMode,
): List<PairedBluetoothDeviceUi> {
    return rawDevices
        .filter { (_, mac, _) -> mac.isNotBlank() }
        .map { (rawName, mac, majorClass) ->
            val cleanName = rawName.trim().ifBlank { "Unnamed Device" }
            val lower = cleanName.lowercase()
            val isAudioVideo = majorClass == BluetoothClass.Device.Major.AUDIO_VIDEO
            val matchesCarKeyword = CAR_STEREO_KEYWORDS.any { lower.contains(it) }
            val matchesObdKeyword = OBD_KEYWORDS.any { lower.contains(it) }

            val (score, label) = when (mode) {
                BluetoothPickerMode.CAR_STEREO -> when {
                    matchesCarKeyword && isAudioVideo -> 100 to "Car Audio"
                    matchesCarKeyword -> 85 to "Car / BT"
                    isAudioVideo -> 70 to "Audio / BT"
                    matchesObdKeyword -> 10 to "OBD Adapter"
                    else -> 30 to "Bluetooth"
                }

                BluetoothPickerMode.OBD_ADAPTER -> when {
                    matchesObdKeyword -> 100 to "OBD-II"
                    !isAudioVideo && !matchesCarKeyword -> 50 to "Serial / BLE"
                    else -> 20 to "Audio / Other"
                }
            }

            PairedBluetoothDeviceUi(
                name = cleanName,
                macAddress = mac,
                categoryLabel = label,
                priorityScore = score,
            )
        }
        .sortedWith(
            compareByDescending<PairedBluetoothDeviceUi> { it.priorityScore }
                .thenBy { it.name.lowercase() }
        )
}

@SuppressLint("MissingPermission")
fun loadPairedBluetoothDevices(
    context: Context,
    mode: BluetoothPickerMode,
): BluetoothLoadResult {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return BluetoothLoadResult.PermissionRequired
        }
    }

    val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        ?: return BluetoothLoadResult.BluetoothUnavailable
    val adapter = manager.adapter ?: return BluetoothLoadResult.BluetoothUnavailable
    if (!adapter.isEnabled) {
        return BluetoothLoadResult.BluetoothDisabled
    }

    val rawDevices = runCatching {
        adapter.bondedDevices.orEmpty().map { device ->
            val devName = runCatching { device.name }.getOrNull().orEmpty()
            val devMac = runCatching { device.address }.getOrNull().orEmpty()
            val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass ?: 0 }.getOrDefault(0)
            Triple(devName, devMac, majorClass)
        }
    }.getOrDefault(emptyList())

    return BluetoothLoadResult.Success(classifyAndSortPairedDevices(rawDevices, mode))
}

@Composable
fun BluetoothDevicePickerDialog(
    mode: BluetoothPickerMode,
    selectedMac: String,
    onDismiss: () -> Unit,
    onSelectDevice: (name: String, macAddress: String) -> Unit,
    onClearSelection: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var reloadNonce by remember { mutableIntStateOf(0) }
    var permissionRequestedOnce by remember { mutableStateOf(false) }

    val loadResult = remember(reloadNonce, mode) {
        loadPairedBluetoothDevices(context, mode)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        reloadNonce++
    }

    LaunchedEffect(loadResult) {
        if (loadResult is BluetoothLoadResult.PermissionRequired &&
            !permissionRequestedOnce &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            permissionRequestedOnce = true
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    val title = when (mode) {
        BluetoothPickerMode.CAR_STEREO -> "เลือก Bluetooth เครื่องเสียงรถ"
        BluetoothPickerMode.OBD_ADAPTER -> "เลือก Bluetooth OBD-II"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { reloadNonce++ }) {
                    Icon(Icons.Default.Refresh, contentDescription = "รีเฟรชรายการ Bluetooth")
                }
            }
        },
        text = {
            when (loadResult) {
                is BluetoothLoadResult.PermissionRequired -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "กรุณาอนุญาตสิทธิ์เข้าถึงอุปกรณ์ Bluetooth ที่เชื่อมต่อใกล้เคียง (BLUETOOTH_CONNECT) เพื่อดึงรายชื่อ Bluetooth จากในเครื่อง",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("ขออนุญาตเข้าถึง Bluetooth")
                            }
                        }
                    }
                }

                is BluetoothLoadResult.BluetoothUnavailable -> {
                    Text(
                        text = "อุปกรณ์นี้ไม่รองรับ Bluetooth",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                is BluetoothLoadResult.BluetoothDisabled -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Bluetooth ในเครื่องปิดอยู่ กรุณาเปิด Bluetooth แล้วกดรีเฟรช",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("เปิดตั้งค่า BT")
                            }
                            OutlinedButton(
                                onClick = { reloadNonce++ },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("รีเฟรช")
                            }
                        }
                    }
                }

                is BluetoothLoadResult.Success -> {
                    if (loadResult.devices.isEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "ยังไม่มีอุปกรณ์ Bluetooth ที่จับคู่ (Paired) ไว้ในเครื่องนี้",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("เปิดตั้งค่า Bluetooth เพื่อจับคู่")
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "แตะเพื่อเลือกอุปกรณ์ที่จับคู่ไว้ในเครื่อง (${loadResult.devices.size}):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 300.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(loadResult.devices, key = { it.macAddress }) { dev ->
                                    val isSelected = selectedMac.isNotBlank() &&
                                        dev.macAddress.equals(selectedMac, ignoreCase = true)
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSelected) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectDevice(dev.name, dev.macAddress) },
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = when {
                                                    dev.categoryLabel.contains("OBD", ignoreCase = true) -> Icons.Default.Sensors
                                                    dev.categoryLabel.contains("Audio", ignoreCase = true) ||
                                                        dev.categoryLabel.contains("Car", ignoreCase = true) -> Icons.Default.BluetoothAudio
                                                    else -> Icons.Default.Bluetooth
                                                },
                                                contentDescription = null,
                                                modifier = Modifier.size(22.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = dev.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                Text(
                                                    text = "${dev.macAddress} • ${dev.categoryLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = "Selected",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onClearSelection != null && selectedMac.isNotBlank()) {
                    TextButton(
                        onClick = {
                            onClearSelection()
                            onDismiss()
                        },
                    ) {
                        Text("ล้างค่า")
                    }
                }
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    },
                ) {
                    Text("ตั้งค่า BT")
                }
                TextButton(onClick = onDismiss) {
                    Text("ปิด")
                }
            }
        },
    )
}
