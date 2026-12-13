package com.carhub.app.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.model.ObdAlertSeverity
import com.carhub.app.data.model.ObdConnectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ObdProtocolEngineTest {

    @Test
    fun `pid bitmask parser decodes 0100 through 01A0 supported PIDs`() {
        val pids0100 = ObdProtocolEngine.parseSupportedPids("0100", "41 00 BE 3F A8 13")
        assertTrue(pids0100.contains("0104"))
        assertTrue(pids0100.contains("0105"))
        assertTrue(pids0100.contains("010C"))
        assertTrue(pids0100.contains("010D"))
        assertTrue(pids0100.contains("0110"))
        assertTrue(pids0100.contains("0120"))

        val pids01A0 = ObdProtocolEngine.parseSupportedPids("01A0", "41 A0 04 00 00 00")
        assertTrue(pids01A0.contains("01A6"))
    }

    @Test
    fun `mock adapter pollSnapshot decodes all core PIDs accurately`() {
        val adapter = MockObdAdapter(MockObdAdapter.MockScenario.NORMAL_CRUISE)
        assertTrue(adapter.connect())

        val snap = ObdProtocolEngine.pollSnapshot(adapter, gaugeTotalTicks = 10)
        assertEquals(1500.0, snap.rpm, 0.1)
        assertEquals(62.0, snap.speedKmh, 0.1)
        assertEquals(89.0, snap.coolantTempC, 0.1)
        assertEquals(14.1, snap.batteryVoltage, 0.05)
        assertEquals(65.1, snap.fuelLevelPercent!!, 0.2)
        assertEquals(6.5, snap.fuelTicks!!, 0.01)
        assertEquals(24500.0, snap.obdOdometerKm!!, 0.1)
        assertEquals(11.4, snap.mafGramsPerSec, 0.05)
        assertTrue(snap.alerts.isEmpty())
    }

    @Test
    fun `health alerts trigger for coolant overheat, weak 12V battery, and alternator faults`() {
        val overheat = MockObdAdapter(MockObdAdapter.MockScenario.OVERHEAT_AND_ALTERNATOR_FAULT)
        val snapHot = ObdProtocolEngine.pollSnapshot(overheat)
        assertTrue(snapHot.alerts.any { it.code == "COOLANT_CRITICAL" && it.severity == ObdAlertSeverity.CRITICAL })
        assertTrue(snapHot.alerts.any { it.code == "ALTERNATOR_UNDERCHARGE" })

        val weakBatt = MockObdAdapter(MockObdAdapter.MockScenario.ENGINE_OFF_WEAK_BATTERY)
        val snapWeak = ObdProtocolEngine.pollSnapshot(weakBatt)
        assertTrue(snapWeak.alerts.any { it.code == "BATTERY_LOW" })

        val overchargeAlerts = ObdProtocolEngine.evaluateHealthAlerts(rpm = 1800.0, coolantTempC = 90.0, batteryVoltage = 15.2)
        assertTrue(overchargeAlerts.any { it.code == "ALTERNATOR_OVERCHARGE" })

        val warnAt1119 = ObdProtocolEngine.evaluateHealthAlerts(rpm = 1500.0, coolantTempC = 111.9, batteryVoltage = 14.0)
        assertTrue(warnAt1119.any { it.code == "COOLANT_HIGH" && it.severity == ObdAlertSeverity.WARNING })
        assertFalse(warnAt1119.any { it.code == "COOLANT_CRITICAL" })

        val critAt1120 = ObdProtocolEngine.evaluateHealthAlerts(rpm = 1500.0, coolantTempC = 112.0, batteryVoltage = 14.0)
        assertTrue(critAt1120.any { it.code == "COOLANT_CRITICAL" && it.severity == ObdAlertSeverity.CRITICAL })
    }

    @Test
    fun `parseWifiHostPort and createTransport route OBD connection types accurately`() {
        assertEquals("192.168.0.10" to 35000, ObdProtocolEngine.parseWifiHostPort(""))
        assertEquals("192.168.1.50" to 35000, ObdProtocolEngine.parseWifiHostPort("192.168.1.50"))
        assertEquals("192.168.0.15" to 23000, ObdProtocolEngine.parseWifiHostPort("192.168.0.15:23000"))

        val context: Context = ApplicationProvider.getApplicationContext()
        val bt = ObdProtocolEngine.createTransport(
            context,
            ObdConnectionProfile(ObdConnectionType.BLUETOOTH_SPP, "00:1D:A5:68:98:8A"),
        )
        assertTrue(bt is BluetoothSppObdAdapter)

        val wifi = ObdProtocolEngine.createTransport(
            context,
            ObdConnectionProfile(ObdConnectionType.WIFI_TCP, "192.168.0.10:35000"),
        )
        assertTrue(wifi is WifiTcpObdAdapter)

        val mock = ObdProtocolEngine.createTransport(
            context,
            ObdConnectionProfile(ObdConnectionType.MOCK, "MOCK-ELM327"),
        )
        assertTrue(mock is MockObdAdapter)

        val ble = ObdProtocolEngine.createTransport(
            context,
            ObdConnectionProfile(ObdConnectionType.BLE_GATT, "AA:BB:CC:DD:EE:FF"),
        )
        assertTrue(ble is DisconnectedObdAdapter)
        assertFalse(ble.connect())
    }

    @Test
    fun `mode 03 and 07 decode bilingual TH EN DTCs and mode 04 requires 2-step token`() {
        val adapter = MockObdAdapter()
        val confirmed = ObdProtocolEngine.parseDtcResponse("03", adapter.sendCommand("03"))
        assertEquals(2, confirmed.size)
        assertEquals("P0171", confirmed[0].code)
        assertEquals("P0301", confirmed[1].code)
        assertTrue(confirmed[0].descriptionTh.isNotBlank())

        val pending = ObdProtocolEngine.parseDtcResponse("07", adapter.sendCommand("07"))
        assertEquals(1, pending.size)
        assertEquals("P0420", pending[0].code)
        assertEquals("07_PENDING", pending[0].modeType)

        // Mode 04 2-step guard rejects wrong token
        val token = ObdProtocolEngine.requestClearToken("veh_1", nowMs = 10_000L)
        assertFalse(ObdProtocolEngine.confirmClearDtc(adapter, token, "WRONG", nowMs = 15_000L))
        assertFalse(adapter.dtcsCleared)

        assertTrue(ObdProtocolEngine.confirmClearDtc(adapter, token, token.token, nowMs = 20_000L))
        assertTrue(adapter.dtcsCleared)
        assertTrue(ObdProtocolEngine.parseDtcResponse("03", adapter.sendCommand("03")).isEmpty())
    }

    @Test
    fun `speed integration computes trip distance from OBD speed samples`() {
        // 60 km/h for 30 minutes (1,800,000 ms) = 30.0 km
        val samples = listOf(0L to 60.0, 900_000L to 60.0, 1_800_000L to 60.0)
        val dist = ObdProtocolEngine.integrateSpeedDistanceKm(samples)
        assertNotNull(dist)
        assertEquals(30.0, dist, 0.01)
    }
}
