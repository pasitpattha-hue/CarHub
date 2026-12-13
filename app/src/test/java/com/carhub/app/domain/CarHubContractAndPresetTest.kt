package com.carhub.app.domain

import com.carhub.app.data.model.CarHubDriveWorkbook
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarHubContractAndPresetTest {

    @Test
    fun `all 5 vehicle fuel modes generate complete fluid, consumable, care, and renewal presets`() {
        VehicleFuelMode.entries.forEach { mode ->
            val presets = MaintenancePresetCatalog.presetsFor(mode)
            val keys = presets.map { it.itemKey }.toSet()
            assertTrue("$mode missing transmission_fluid", keys.contains("transmission_fluid"))
            assertTrue("$mode missing brake_fluid", keys.contains("brake_fluid"))
            assertTrue("$mode missing coolant", keys.contains("coolant"))
            assertTrue("$mode missing diff_fluid", keys.contains("diff_fluid"))
            assertTrue("$mode missing tire_pressure", keys.contains("tire_pressure"))
            assertTrue("$mode missing car_wash", keys.contains("car_wash"))
            assertTrue("$mode missing insurance", keys.contains("insurance"))
            assertTrue("$mode missing prb", keys.contains("prb"))
            assertTrue("$mode missing annual_tax", keys.contains("annual_tax"))
            assertTrue("$mode missing tro_inspection", keys.contains("tro_inspection"))
            assertTrue("$mode missing drivers_license", keys.contains("drivers_license"))
            assertTrue("$mode missing car_loan", keys.contains("car_loan"))
        }
    }

    @Test
    fun `12-tab drive workbook contract and money 2-decimal precision match spec`() {
        assertEquals(12, CarHubDriveWorkbook.TAB_NAMES.size)
        assertTrue(CarHubDriveWorkbook.TAB_NAMES.contains("ANALYTICS_HUB_OUTBOX"))
        assertEquals(123.46, roundMoney(123.455), 0.0001)
        assertEquals("645.21", formatMoney2Dec(645.214))
        assertTrue(com.carhub.app.data.remote.CarHubCloudSyncClient.isLegacyAutoPresetScheduleId("veh_real_engine_oil"))
        assertTrue(com.carhub.app.data.remote.CarHubCloudSyncClient.isLegacyAutoPresetScheduleId("preset-coolant"))
    }
}
