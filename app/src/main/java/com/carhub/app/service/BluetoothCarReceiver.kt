package com.carhub.app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.core.content.IntentCompat
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

class BluetoothCarReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        when (action) {
            ParkingAutoSaver.ACTION_UPDATE_PILLAR -> {
                val parkingId = intent.getStringExtra(ParkingAutoSaver.EXTRA_PARKING_ID) ?: return
                val inputText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(ParkingAutoSaver.KEY_PILLAR_INPUT)
                    ?.toString()
                    ?.trim()
                    ?: return
                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val spot = dao.getActiveParkingSpot()
                        if (spot != null && spot.id == parkingId) {
                            dao.upsertParkingLog(spot.copy(floorZonePillar = inputText, updatedAt = Instant.now().toString()))
                        }
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }

            ParkingAutoSaver.ACTION_START_TIMER -> {
                val parkingId = intent.getStringExtra(ParkingAutoSaver.EXTRA_PARKING_ID) ?: return
                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val spot = dao.getActiveParkingSpot()
                        if (spot != null && spot.id == parkingId) {
                            val expiresAt = System.currentTimeMillis() + (120 * 60_000L)
                            dao.upsertParkingLog(
                                spot.copy(
                                    timerMinutes = 120,
                                    timerExpiresAtMs = expiresAt,
                                    updatedAt = Instant.now().toString(),
                                )
                            )
                        }
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }

            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    ?: return
                val deviceAddress = runCatching { device.address }.getOrNull().orEmpty()
                val deviceName = runCatching { device.name }.getOrNull().orEmpty()
                val pendingResult: PendingResult? = goAsync()

                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val vehicles = dao.getVehiclesByYear(LocalDate.now().year).ifEmpty {
                            dao.getAvailableYears().firstOrNull()?.let { dao.getVehiclesByYear(it) }.orEmpty()
                        }
                        val matchedVehicle = vehicles.firstOrNull { v ->
                            (v.btStereoMac.isNotBlank() && v.btStereoMac.equals(deviceAddress, ignoreCase = true)) ||
                                (v.btStereoName.isNotBlank() && deviceName.contains(v.btStereoName, ignoreCase = true)) ||
                                (v.obdAddress.isNotBlank() && v.obdAddress.equals(deviceAddress, ignoreCase = true))
                        } ?: return@launch

                        val trigger = if (matchedVehicle.obdAddress.equals(deviceAddress, ignoreCase = true)) {
                            TriggerSource.OBD_AUTO
                        } else {
                            TriggerSource.BT_STEREO
                        }

                        if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                            DriveTriggerLauncher.startTripForTrigger(
                                context = context,
                                vehicleId = matchedVehicle.id,
                                triggerSource = trigger,
                            )
                        } else {
                            DriveTriggerLauncher.endTripForTrigger(
                                context = context,
                                vehicleId = matchedVehicle.id,
                                triggerSource = trigger,
                                saveParking = true,
                            )
                        }
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }
        }
    }
}
