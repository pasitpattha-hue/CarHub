package com.carhub.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource

data class BondedBluetoothSnapshot(
    val address: String,
    val name: String,
    val isConnected: Boolean,
    val isCarAudioClass: Boolean,
)

/**
 * Inspects real bonded/connected Bluetooth state (Car Stereo & OBD-II) so trip distance
 * tracking seamlessly fuses Bluetooth + Android Auto and stays active when Android Auto
 * drops while the phone is still connected to the vehicle's Bluetooth audio/handsfree.
 */
object CarBluetoothStateMonitor {

    private val CAR_AUDIO_NAME_HINTS = listOf(
        "car",
        "auto",
        "finnix",
        "alpha",
        "hft",
        "honda",
        "toyota",
        "nissan",
        "mazda",
        "bt",
        "audio",
    )

    fun findConnectedVehicle(
        snapshots: List<BondedBluetoothSnapshot>,
        vehicles: List<VehicleEntity>,
    ): Pair<VehicleEntity, TriggerSource>? {
        if (snapshots.isEmpty() || vehicles.isEmpty()) return null
        for (snap in snapshots) {
            if (!snap.isConnected) continue
            val matched = BluetoothCarReceiver.matchVehicleForBluetoothDevice(
                vehicles = vehicles,
                deviceAddress = snap.address,
                deviceName = snap.name,
                isCarAudioClass = snap.isCarAudioClass,
            )
            if (matched != null) return matched
        }
        return null
    }

    fun isVehicleConnectedInSnapshot(
        snapshots: List<BondedBluetoothSnapshot>,
        vehicle: VehicleEntity,
    ): Boolean = findConnectedVehicle(snapshots, listOf(vehicle)) != null

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun queryBondedSnapshots(context: Context): List<BondedBluetoothSnapshot> {
        if (!hasBluetoothConnectPermission(context)) return emptyList()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return emptyList()
        val adapter = btManager.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()

        val gattConnectedAddresses = runCatching {
            btManager.getConnectedDevices(BluetoothProfile.GATT)
                .mapNotNull { runCatching { it.address }.getOrNull()?.uppercase() }
                .toSet()
        }.getOrDefault(emptySet())

        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        return bonded.mapNotNull { device ->
            val address = runCatching { device.address }.getOrNull()?.trim().orEmpty()
            if (address.isBlank()) return@mapNotNull null
            val name = runCatching { device.name }.getOrNull()?.trim().orEmpty()
            val isReflectConnected = runCatching {
                device.javaClass.getMethod("isConnected").invoke(device) as? Boolean ?: false
            }.getOrDefault(false)
            val isConnected = isReflectConnected || address.uppercase() in gattConnectedAddresses

            val btClass = runCatching { device.bluetoothClass }.getOrNull()
            val lowerName = name.lowercase()
            val isCarAudioClass = btClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                btClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                btClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                CAR_AUDIO_NAME_HINTS.any { hint -> lowerName.contains(hint) }

            BondedBluetoothSnapshot(
                address = address,
                name = name,
                isConnected = isConnected,
                isCarAudioClass = isCarAudioClass,
            )
        }
    }

    fun isVehicleBluetoothConnected(context: Context, vehicle: VehicleEntity): Boolean =
        isVehicleConnectedInSnapshot(queryBondedSnapshots(context), vehicle)

    fun isDeviceStillConnected(context: Context, deviceAddress: String): Boolean {
        if (deviceAddress.isBlank()) return false
        return queryBondedSnapshots(context).any {
            it.isConnected && it.address.equals(deviceAddress, ignoreCase = true)
        }
    }

    fun findConnectedVehicle(
        context: Context,
        vehicles: List<VehicleEntity>,
    ): Pair<VehicleEntity, TriggerSource>? =
        findConnectedVehicle(queryBondedSnapshots(context), vehicles)
}
