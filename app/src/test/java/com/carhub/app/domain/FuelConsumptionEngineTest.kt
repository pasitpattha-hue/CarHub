package com.carhub.app.domain

import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.model.VehicleFuelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelConsumptionEngineTest {

    @Test
    fun `snapTicks enforces 0_5 step and bounds`() {
        assertEquals(3.5, FuelConsumptionEngine.snapTicks(3.4, 10), 0.001)
        assertEquals(4.0, FuelConsumptionEngine.snapTicks(3.8, 10), 0.001)
        assertEquals(0.0, FuelConsumptionEngine.snapTicks(-1.0, 10), 0.001)
        assertEquals(10.0, FuelConsumptionEngine.snapTicks(12.0, 10), 0.001)
    }

    @Test
    fun `full-tank to full-tank across intermediate partial fill computes exact km per liter`() {
        val logs = listOf(
            FuelLogEntity("1", "v1", 2026, "2026-10-01", 10000.0, 30.0, 35.0, 1050.0, true, 2.5, 10.0, updatedAt = ""),
            FuelLogEntity("2", "v1", 2026, "2026-10-10", 10300.0, 12.0, 36.0, 432.0, false, 5.5, 8.5, updatedAt = ""),
            FuelLogEntity("3", "v1", 2026, "2026-10-20", 10720.0, 36.0, 36.0, 1296.0, true, 3.0, 10.0, updatedAt = ""),
        )
        val results = FuelConsumptionEngine.evaluateLogs(logs, VehicleFuelMode.HYBRID, tankCapacityLiters = 40.0, gaugeTotalTicks = 10)
        assertEquals(3, results.size)

        // Log 2 is partial: prevAfter=10.0, currBefore=5.5 -> 4.5 ticks * (40/10 = 4L/tick) = 18.0L -> 300/18 = 16.67
        // Note: tank capacity auto-calibrates from log1 (30/(7.5/10)=40) and log3 (36/(7/10)=51.43 rejected > +25%) => 40.0
        assertEquals("GAUGE_TICKS", results[1].estimationMethod)
        assertEquals(18.0, results[1].effectiveConsumedUnits, 0.01)
        assertEquals(16.67, results[1].kmPerUnit!!, 0.01)

        // Log 3 closes full-to-full span: 10720 - 10000 = 720 km, units = 12 + 36 = 48 L -> 720 / 48 = 15.00 km/L
        assertEquals("FULL_TO_FULL", results[2].estimationMethod)
        assertEquals(720.0, results[2].distanceKm, 0.01)
        assertEquals(48.0, results[2].effectiveConsumedUnits, 0.01)
        assertEquals(15.0, results[2].kmPerUnit!!, 0.01)
    }

    @Test
    fun `calibrateTankCapacity refines tank size within 25 percent tolerance`() {
        val logs = listOf(
            FuelLogEntity("1", "v1", 2026, "2026-11-01", 10000.0, 35.2, 35.0, 1232.0, true, 2.0, 10.0, updatedAt = ""), // 35.2 * (10/8) = 44.0L
        )
        val calibrated = FuelConsumptionEngine.calibrateTankCapacity(logs, nominalCapacityLiters = 40.0, totalTicks = 10)
        assertNotNull(calibrated)
        assertEquals(44.0, calibrated!!, 0.01)
    }

    @Test
    fun `ev kwh mode calculates km per kwh and kwh per 100km`() {
        val logs = listOf(
            FuelLogEntity("ev1", "v_ev", 2026, "2026-11-01", 5000.0, 40.0, 7.5, 300.0, true, 3.0, 10.0, updatedAt = ""),
            FuelLogEntity("ev2", "v_ev", 2026, "2026-11-08", 5300.0, 45.0, 7.5, 337.5, true, 2.5, 10.0, updatedAt = ""),
        )
        val results = FuelConsumptionEngine.evaluateLogs(logs, VehicleFuelMode.EV, tankCapacityLiters = 60.0, gaugeTotalTicks = 10)
        assertEquals("EV_KWH", results[1].estimationMethod)
        assertEquals(6.67, results[1].kmPerUnit!!, 0.01) // 300 / 45
        assertEquals(15.0, results[1].kwhPer100Km!!, 0.01) // (45 / 300) * 100
        assertTrue(results[1].costPerKm!! > 1.0)
    }

    @Test
    fun `computeUnitsFromAmount computes exact 2-decimal liters from Baht and price per liter`() {
        assertEquals(27.36, FuelConsumptionEngine.computeUnitsFromAmount(1000.0, 36.55), 0.001)
        assertEquals(14.29, FuelConsumptionEngine.computeUnitsFromAmount(500.0, 35.00), 0.001)
        assertEquals(0.0, FuelConsumptionEngine.computeUnitsFromAmount(500.0, 0.0), 0.001)
        assertEquals(0.0, FuelConsumptionEngine.computeUnitsFromAmount(-100.0, 35.00), 0.001)
    }

    @Test
    fun `whole-tick digital gauge snaps to integers and formats without trailing dot zero`() {
        assertEquals(3.0, FuelConsumptionEngine.snapTicks(3.3, totalTicks = 8, allowHalfTicks = false), 0.001)
        assertEquals(4.0, FuelConsumptionEngine.snapTicks(3.6, totalTicks = 8, allowHalfTicks = false), 0.001)
        assertEquals(8.0, FuelConsumptionEngine.snapTicks(9.5, totalTicks = 8, allowHalfTicks = false), 0.001)
        assertEquals(3.5, FuelConsumptionEngine.snapTicks(3.3, totalTicks = 8, allowHalfTicks = true), 0.001)

        assertEquals(4.0, FuelConsumptionEngine.percentToTicks(44.0, totalTicks = 8, allowHalfTicks = false), 0.001)
        assertEquals(3.5, FuelConsumptionEngine.percentToTicks(44.0, totalTicks = 8, allowHalfTicks = true), 0.001)

        assertEquals("3", FuelConsumptionEngine.formatTickValue(3.0))
        assertEquals("3.5", FuelConsumptionEngine.formatTickValue(3.5))
    }
}
