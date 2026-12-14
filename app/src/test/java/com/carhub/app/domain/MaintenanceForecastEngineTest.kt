package com.carhub.app.domain

import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.ObligationConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceForecastEngineTest {

    @Test
    fun `whichever comes first uses live estimated ODO and days to rank due items`() {
        val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(
            lastConfirmedOdoKm = 24000.0,
            pendingTripsKm = 180.0,
        )
        assertEquals(24180.0, liveOdo, 0.01)

        val oilSchedule = MaintenanceScheduleEntity(
            id = "s1", vehicleId = "v1", year = 2026, category = MaintenanceCategory.PM_SCHEDULED,
            itemKey = "engine_oil", title = "Engine Oil", titleTh = "น้ำมันเครื่อง",
            intervalKm = 10000.0, intervalDays = 180, lastDoneOdoKm = 14500.0,
            lastDoneDate = "2026-09-01", baselineCost = 1850.0, updatedAt = "",
        )
        val insSchedule = MaintenanceScheduleEntity(
            id = "s2", vehicleId = "v1", year = 2026, category = MaintenanceCategory.TAX_INSURANCE,
            itemKey = "insurance", title = "Motor Insurance", titleTh = "ประกันภัย",
            intervalKm = null, intervalDays = 365, lastDoneOdoKm = 14500.0,
            lastDoneDate = "2025-12-20", baselineCost = 16500.0, updatedAt = "",
        )

        val history = listOf(
            MaintenanceLogEntity("m1", "v1", "s1", 2026, MaintenanceCategory.PM_SCHEDULED, "engine_oil", "Oil", "2026-09-01", 14500.0, 1500.0, 500.0, 2000.0, updatedAt = ""),
            MaintenanceLogEntity("m2", "v1", "s1", 2025, MaintenanceCategory.PM_SCHEDULED, "engine_oil", "Oil", "2025-12-01", 5000.0, 1600.0, 500.0, 2100.0, updatedAt = ""),
        )

        val forecasts = MaintenanceForecastEngine.evaluateSchedules(
            schedules = listOf(oilSchedule, insSchedule),
            historyLogs = history,
            liveEstimatedOdoKm = liveOdo,
            todayIso = "2026-12-01",
        )

        val oil = forecasts.first { it.schedule.itemKey == "engine_oil" }
        assertEquals("KM", oil.triggerReason)
        assertEquals(320.0, oil.remainingKm!!, 0.01) // 24500 - 24180
        assertTrue(oil.isDueSoon)
        assertEquals(2050.0, oil.estimatedCost, 0.01) // avg of 2000 and 2100
        assertEquals(ObligationConfidence.HISTORICAL_AVG, oil.confidence)

        val obligations = MaintenanceForecastEngine.buildUpcomingObligations(
            forecasts = forecasts,
            horizonDays = 90L,
            updatedAt = "2026-12-01T10:00:00Z",
        )
        assertEquals(2, obligations.size)
        assertTrue(obligations.all { it.sourceApp == "car_hub" })
    }

    @Test
    fun `split parts and labor prevents double counting pre-bought parts in hub outbox`() {
        val preBought = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
            logId = "m100",
            vehicleId = "v1",
            scheduleId = "s1",
            year = 2026,
            category = MaintenanceCategory.PARTS_REPAIR,
            itemKey = "brake_pads",
            title = "Front Brake Pads",
            date = "2026-12-01",
            odometerKm = 24200.0,
            partsCost = 1800.0,
            laborCost = 450.0,
            partsPreBought = true,
            existingPartsTxRefId = "money_tx_991",
            workshopName = "Local Garage",
            updatedAt = "2026-12-01T12:00:00Z",
        )
        assertEquals(2250.0, preBought.maintenanceLog.totalCost, 0.01)
        assertEquals("money_tx_991", preBought.maintenanceLog.linkedPartsTxRefId)
        assertEquals(1, preBought.outboxEvents.size)
        assertEquals(450.0, preBought.outboxEvents.first().amount, 0.01)
        assertEquals("pending_review", preBought.outboxEvents.first().status)

        val normalSplit = MaintenanceForecastEngine.buildSplitMaintenanceSubmission(
            logId = "m101",
            vehicleId = "v1",
            scheduleId = "s1",
            year = 2026,
            category = MaintenanceCategory.PM_SCHEDULED,
            itemKey = "engine_oil",
            title = "Engine Oil",
            date = "2026-12-01",
            odometerKm = 24200.0,
            partsCost = 1500.0,
            laborCost = 300.0,
            partsPreBought = false,
            updatedAt = "2026-12-01T12:00:00Z",
        )
        assertEquals(2, normalSplit.outboxEvents.size)
        assertEquals(1800.0, normalSplit.outboxEvents.sumOf { it.amount }, 0.01)
    }

    @Test
    fun `resolvePartWearTier enforces 0-35 green, 36-70 yellow, and 71+ red thresholds`() {
        assertEquals(com.carhub.app.ui.components.PartWearTier.FRESH_GREEN, com.carhub.app.ui.components.resolvePartWearTier(0))
        assertEquals(com.carhub.app.ui.components.PartWearTier.FRESH_GREEN, com.carhub.app.ui.components.resolvePartWearTier(35))
        assertEquals(com.carhub.app.ui.components.PartWearTier.HALF_LIFE_AMBER, com.carhub.app.ui.components.resolvePartWearTier(36))
        assertEquals(com.carhub.app.ui.components.PartWearTier.HALF_LIFE_AMBER, com.carhub.app.ui.components.resolvePartWearTier(70))
        assertEquals(com.carhub.app.ui.components.PartWearTier.DUE_RED, com.carhub.app.ui.components.resolvePartWearTier(71))
        assertEquals(com.carhub.app.ui.components.PartWearTier.DUE_RED, com.carhub.app.ui.components.resolvePartWearTier(125))

        assertEquals(
            com.carhub.app.ui.components.AnatomySubsystem.AC_CABIN,
            com.carhub.app.ui.components.classifyPartSubsystem("พัดลม Blower แอร์", "blower", MaintenanceCategory.PARTS_REPAIR),
        )
        assertEquals(
            com.carhub.app.ui.components.AnatomySubsystem.CHASSIS_BRAKES,
            com.carhub.app.ui.components.classifyPartSubsystem("ปีกนก + โช้คฝาท้าย", "suspension", MaintenanceCategory.PARTS_REPAIR),
        )
    }
}
