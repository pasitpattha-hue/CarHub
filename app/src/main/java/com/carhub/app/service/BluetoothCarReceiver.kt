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
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

class BluetoothCarReceiver : BroadcastReceiver() {

    companion object {
        private val PLACEHOLDER_MACS = setOf(
            "00:11:22:33:44:55",
            "00:1D:A5:00:00:01",
            "00:1D:A5:00:00:02",
        )
        private val PLACEHOLDER_BT_NAMES = setOf(
            "car-stereo-demo",
            "ev-infotainment-demo",
            "honda hft (demo)",
        )

        fun isRealBoundBluetooth(btMac: String, btName: String): Boolean {
            val cleanMac = btMac.trim().uppercase()
            val cleanName = btName.trim().lowercase()
            val hasRealMac = cleanMac.isNotBlank() && cleanMac !in PLACEHOLDER_MACS
            val hasRealName = cleanName.isNotBlank() && cleanName !in PLACEHOLDER_BT_NAMES
            return hasRealMac || hasRealName
        }

        internal fun matchVehicleForBluetoothDevice(
            vehicles: List<VehicleEntity>,
            deviceAddress: String,
            deviceName: String,
            @Suppress("UNUSED_PARAMETER") isCarAudioClass: Boolean = false,
        ): Pair<VehicleEntity, TriggerSource>? {
            if (vehicles.isEmpty()) return null
            val cleanAddress = deviceAddress.trim()
            val cleanName = deviceName.trim()

            // Strict whitelist matching ONLY: never auto-start for unselected earbuds, speakers, or other cars.
            for (v in vehicles) {
                val boundMac = v.btStereoMac.trim()
                val boundName = v.btStereoName.trim()
                val hasRealMac = boundMac.isNotBlank() && boundMac.uppercase() !in PLACEHOLDER_MACS
                val hasRealName = boundName.isNotBlank() && boundName.lowercase() !in PLACEHOLDER_BT_NAMES

                if (hasRealMac) {
                    if (cleanAddress.isNotBlank() && boundMac.equals(cleanAddress, ignoreCase = true)) {
                        return v to TriggerSource.BT_STEREO
                    }
                } else if (hasRealName) {
                    if (cleanName.isNotBlank() && cleanName.equals(boundName, ignoreCase = true)) {
                        return v to TriggerSource.BT_STEREO
                    }
                }

                val boundObd = v.obdAddress.trim()
                val isBluetoothObd = v.obdConnectionType != ObdConnectionType.MOCK &&
                    v.obdConnectionType != ObdConnectionType.WIFI_TCP
                if (isBluetoothObd &&
                    boundObd.isNotBlank() &&
                    boundObd.uppercase() !in PLACEHOLDER_MACS &&
                    cleanAddress.isNotBlank() &&
                    boundObd.equals(cleanAddress, ignoreCase = true)
                ) {
                    return v to TriggerSource.OBD_AUTO
                }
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
