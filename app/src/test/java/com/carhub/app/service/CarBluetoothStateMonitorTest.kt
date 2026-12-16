package com.carhub.app.service

import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarBluetoothStateMonitorTest {

    private val sampleVehicle = VehicleEntity(
        id = "veh_demo_01",
        year = 2026,
        name = "Primary Car",
        plateNumber = "1234",
        makeModel = "Compact",
        fuelMode = VehicleFuelMode.GASOLINE,
        currentOdoKm = 45200.0,
        lastConfirmedOdoKm = 45200.0,
        tankCapacityLiters = 41.0,
        gaugeTotalTicks = 10,
        btStereoName = "CAR-HEADUNIT-BT",
        btStereoMac = "02:00:00:AA:BB:CC",
        isPrimary = true,
        updatedAt = "2026-12-13T00:00:00Z",
    )

    @Test
    fun `findConnectedVehicle matches bonded connected car stereo by MAC or name`() {
        val byMac = CarBluetoothStateMonitor.findConnectedVehicle(
            snapshots = listOf(
                BondedBluetoothSnapshot("11:22:33:44:55:66", "Earbuds", isConnected = true, isCarAudioClass = false),
                BondedBluetoothSnapshot("02:00:00:AA:BB:CC", "CAR-HEADUNIT-BT", isConnected = true, isCarAudioClass = true),
            ),
            vehicles = listOf(sampleVehicle),
        )
        assertNotNull(byMac)
        assertEquals("veh_demo_01", byMac!!.first.id)
        assertEquals(TriggerSource.BT_STEREO, byMac.second)

        val disconnected = CarBluetoothStateMonitor.findConnectedVehicle(
            snapshots = listOf(
                BondedBluetoothSnapshot("02:00:00:AA:BB:CC", "CAR-HEADUNIT-BT", isConnected = false, isCarAudioClass = true),
            ),
            vehicles = listOf(sampleVehicle),
        )
        assertNull(disconnected)

        val unboundVehicle = sampleVehicle.copy(btStereoName = "", btStereoMac = "")
        val randomAudioWhenUnbound = CarBluetoothStateMonitor.findConnectedVehicle(
            snapshots = listOf(
                BondedBluetoothSnapshot("AA:BB:CC:11:22:33", "JBL Flip 6", isConnected = true, isCarAudioClass = true),
            ),
            vehicles = listOf(unboundVehicle),
        )
        assertNull(randomAudioWhenUnbound)
    }

    @Test
    fun `resolveEndWithBluetoothFallback keeps tracking on BT_STEREO when Android Auto drops while BT is still connected`() {
        // Case 1: Only ANDROID_AUTO was in activeTriggers, AA drops while Bluetooth is still connected
        val (next1, shouldFinish1) = LiveDriveBus.resolveEndWithBluetoothFallback(
            current = setOf(TriggerSource.ANDROID_AUTO),
            event = TriggerEvent.End(TriggerSource.ANDROID_AUTO, forceEnd = false),
            isBluetoothStillConnected = true,
            allowBluetoothFallback = true,
        )
        assertFalse(shouldFinish1)
        assertEquals(setOf(TriggerSource.BT_STEREO), next1)

        // Case 2: Both AA and BT connected, AA drops -> BT remains active
        val (next2, shouldFinish2) = LiveDriveBus.resolveEndWithBluetoothFallback(
            current = setOf(TriggerSource.ANDROID_AUTO, TriggerSource.BT_STEREO),
            event = TriggerEvent.End(TriggerSource.ANDROID_AUTO, forceEnd = false),
            isBluetoothStillConnected = true,
            allowBluetoothFallback = true,
        )
        assertFalse(shouldFinish2)
        assertEquals(setOf(TriggerSource.BT_STEREO), next2)

        // Case 3: Both AA and BT are disconnected -> finishes trip
        val (next3, shouldFinish3) = LiveDriveBus.resolveEndWithBluetoothFallback(
            current = setOf(TriggerSource.BT_STEREO),
            event = TriggerEvent.End(TriggerSource.BT_STEREO, forceEnd = false),
            isBluetoothStillConnected = false,
            allowBluetoothFallback = true,
        )
        assertTrue(shouldFinish3)
        assertTrue(next3.isEmpty())

        // Case 4: User manually taps stop (forceEnd = true) -> finishes immediately even if BT is connected
        val (next4, shouldFinish4) = LiveDriveBus.resolveEndWithBluetoothFallback(
            current = setOf(TriggerSource.ANDROID_AUTO, TriggerSource.BT_STEREO),
            event = TriggerEvent.End(TriggerSource.MANUAL, forceEnd = true),
            isBluetoothStillConnected = true,
            allowBluetoothFallback = true,
        )
        assertTrue(shouldFinish4)
        assertTrue(next4.isEmpty())
    }
}
