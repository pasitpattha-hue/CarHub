package com.carhub.app.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

class BluetoothCarReceiver : BroadcastReceiver() {

    companion object {
        internal fun matchVehicleForBluetoothDevice(
            vehicles: List<VehicleEntity>,
            deviceAddress: String,
            deviceName: String,
            isCarAudioClass: Boolean,
        ): Pair<VehicleEntity, TriggerSource>? {
            if (vehicles.isEmpty()) return null

            val explicitMatch = vehicles.firstOrNull { v ->
                (v.btStereoMac.isNotBlank() && v.btStereoMac.equals(deviceAddress, ignoreCase = true)) ||
                    (v.btStereoName.isNotBlank() && deviceName.isNotBlank() && deviceName.contains(v.btStereoName, ignoreCase = true)) ||
                    (v.obdAddress.isNotBlank() && v.obdAddress.equals(deviceAddress, ignoreCase = true))
            }
            if (explicitMatch != null) {
                val trigger = if (explicitMatch.obdAddress.isNotBlank() && explicitMatch.obdAddress.equals(deviceAddress, ignoreCase = true)) {
                    TriggerSource.OBD_AUTO
                } else {
                    TriggerSource.BT_STEREO
                }
                return explicitMatch to trigger
            }

            val primary = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull() ?: return null
            val hasUnboundOrDemoBt = primary.btStereoMac.isBlank() || SeedFixtures.isDemoId(primary.id) || primary.btStereoMac == "00:11:22:33:44:55"
            if (isCarAudioClass && hasUnboundOrDemoBt) {
                return primary to TriggerSource.BT_STEREO
            }
            return null
        }
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                if (!CarHubAutomationPrefs.isAutoTripOnBluetooth(context)) return

                val isConnecting: Boolean? = when (action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> true
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                            BluetoothProfile.STATE_CONNECTED -> true
                            BluetoothProfile.STATE_DISCONNECTED -> false
                            else -> null
                        }
                    }
                    else -> null
                }
                if (isConnecting == null) return

                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    ?: return
                val deviceAddress = runCatching { device.address }.getOrNull().orEmpty()
                val deviceName = runCatching { device.name }.getOrNull().orEmpty()
                val btClass = runCatching { device.bluetoothClass }.getOrNull()
                val isCarAudioClass = action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ||
                    action == BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ||
                    btClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                    btClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                    btClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO

                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val vehicles = dao.getVehiclesByYear(LocalDate.now().year).ifEmpty {
                            dao.getAvailableYears().firstOrNull()?.let { dao.getVehiclesByYear(it) }.orEmpty()
                        }
                        val (matchedVehicle, trigger) = matchVehicleForBluetoothDevice(
                            vehicles = vehicles,
                            deviceAddress = deviceAddress,
                            deviceName = deviceName,
                            isCarAudioClass = isCarAudioClass,
                        ) ?: return@launch

                        if (isConnecting) {
                            DriveTriggerLauncher.startTripForTrigger(
                                context = context,
                                vehicleId = matchedVehicle.id,
                                triggerSource = trigger,
                            )
                        } else {
                            // Ignore brief A2DP/Headset profile renegotiation when BT ACL link is still connected
                            if (action != BluetoothDevice.ACTION_ACL_DISCONNECTED &&
                                CarBluetoothStateMonitor.isDeviceStillConnected(context, deviceAddress)
                            ) {
                                return@launch
                            }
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
