package com.carhub.app.domain

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.service.AndroidAutoConnectionReceiver
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.TriggerEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidAutoAutomationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LiveDriveBus.androidAutoStatus.value = AndroidAutoStatus.NOT_CONNECTED
    }

    @Test
    fun `resolveNextActiveTriggers deduplicates BT and Android Auto triggers without resetting`() {
        val (t1, finish1) = LiveDriveBus.resolveNextActiveTriggers(
            current = emptySet(),
            event = TriggerEvent.Start(TriggerSource.BT_STEREO),
        )
        assertEquals(setOf(TriggerSource.BT_STEREO), t1)
        assertFalse(finish1)

        val (t2, finish2) = LiveDriveBus.resolveNextActiveTriggers(
            current = t1,
            event = TriggerEvent.Start(TriggerSource.ANDROID_AUTO),
        )
        assertEquals(setOf(TriggerSource.BT_STEREO, TriggerSource.ANDROID_AUTO), t2)
        assertFalse(finish2)

        // Android Auto disconnects while BT stereo is still active -> trip keeps running
        val (t3, finish3) = LiveDriveBus.resolveNextActiveTriggers(
            current = t2,
            event = TriggerEvent.End(TriggerSource.ANDROID_AUTO),
        )
        assertEquals(setOf(TriggerSource.BT_STEREO), t3)
        assertFalse(finish3)

        // Final trigger disconnects -> trip finishes
        val (t4, finish4) = LiveDriveBus.resolveNextActiveTriggers(
            current = t3,
            event = TriggerEvent.End(TriggerSource.BT_STEREO),
        )
        assertTrue(t4.isEmpty())
        assertTrue(finish4)
    }

    @Test
    fun `resolveNextActiveTriggers ends immediately on forceEnd or last Android Auto disconnect`() {
        val (t1, finish1) = LiveDriveBus.resolveNextActiveTriggers(
            current = setOf(TriggerSource.ANDROID_AUTO),
            event = TriggerEvent.End(TriggerSource.ANDROID_AUTO),
        )
        assertTrue(t1.isEmpty())
        assertTrue(finish1)

        val (t2, finish2) = LiveDriveBus.resolveNextActiveTriggers(
            current = setOf(TriggerSource.BT_STEREO, TriggerSource.ANDROID_AUTO),
            event = TriggerEvent.End(TriggerSource.MANUAL, forceEnd = true),
        )
        assertTrue(t2.isEmpty())
        assertTrue(finish2)
    }

    @Test
    fun `CarHubAutomationPrefs defaults to enabled and persists toggles`() {
        assertTrue(CarHubAutomationPrefs.isAutoTripOnAndroidAuto(context))
        assertTrue(CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(context))

        CarHubAutomationPrefs.setAutoTripOnAndroidAuto(context, false)
        CarHubAutomationPrefs.setAutoParkingOnAndroidAuto(context, false)

        assertFalse(CarHubAutomationPrefs.isAutoTripOnAndroidAuto(context))
        assertFalse(CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(context))

        CarHubAutomationPrefs.setAutoTripOnAndroidAuto(context, true)
        CarHubAutomationPrefs.setAutoParkingOnAndroidAuto(context, true)
        assertTrue(CarHubAutomationPrefs.isAutoTripOnAndroidAuto(context))
        assertTrue(CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(context))
    }

    @Test
    fun `AndroidAutoConnectionReceiver updates LiveDriveBus status on enter and exit car mode`() {
        val receiver = AndroidAutoConnectionReceiver()

        receiver.onReceive(context, Intent(UiModeManager.ACTION_ENTER_CAR_MODE))
        assertEquals(AndroidAutoStatus.PROJECTION, LiveDriveBus.androidAutoStatus.value)

        receiver.onReceive(context, Intent(UiModeManager.ACTION_EXIT_CAR_MODE))
        assertEquals(AndroidAutoStatus.NOT_CONNECTED, LiveDriveBus.androidAutoStatus.value)
    }

    @Test
    fun `BluetoothCarReceiver matches explicit stereo MAC, stereo name, and car audio fallback`() {
        val vehicles = com.carhub.app.data.local.SeedFixtures.demoVehicles()

        val exactMac = com.carhub.app.service.BluetoothCarReceiver.matchVehicleForBluetoothDevice(
            vehicles = vehicles,
            deviceAddress = "00:11:22:33:44:55",
            deviceName = "Unknown",
            isCarAudioClass = false,
        )
        assertEquals(vehicles.first().id, exactMac?.first?.id)
        assertEquals(TriggerSource.BT_STEREO, exactMac?.second)

        val carAudioFallback = com.carhub.app.service.BluetoothCarReceiver.matchVehicleForBluetoothDevice(
            vehicles = vehicles,
            deviceAddress = "99:88:77:66:55:44",
            deviceName = "Honda HFT",
            isCarAudioClass = true,
        )
        assertEquals(vehicles.first().id, carAudioFallback?.first?.id)
        assertEquals(TriggerSource.BT_STEREO, carAudioFallback?.second)
    }

    @Test
    fun `findMatchingHomeGeofence detects HOME arrival and ignores WORK geofence`() {
        val fences = com.carhub.app.data.local.SeedFixtures.demoGeofences()
        val atHome = ParkingAndGeofenceEngine.findMatchingHomeGeofence(13.7564, 100.5018, fences)
        assertEquals("Home (Demo)", atHome?.name)

        val atWork = ParkingAndGeofenceEngine.findMatchingHomeGeofence(13.7295, 100.5310, fences)
        assertEquals(null, atWork)
    }
}
