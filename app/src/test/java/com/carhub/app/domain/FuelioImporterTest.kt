package com.carhub.app.domain

import com.carhub.app.data.model.VehicleFuelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelioImporterTest {

    // 100% synthetic dummy Fuelio CSV fixture with all 7 sections
    private val dummyFuelioCsv = """
        ## Vehicle
        Name,Description,DistUnit,FuelUnit,Tank1Capacity,FuelType
        Demo Sedan,Dummy Hybrid 2024,km,l,40,Hybrid
        ## Log
        Data,Odo (km),Fuel (litres),Full,Price (optional),City (optional),Notes (optional),VolumePrice
        2025-11-01,18000,25.0,1,900.00,Demo Station,Archive 2025 fill,36.00
        2026-02-15,21200,26.0,1,936.00,Demo Station,Jump > 2500 km anomaly,36.00
        2026-06-10,21100,20.0,1,720.00,Demo Station,Decreasing ODO anomaly,36.00
        2011-01-01,21500,22.0,1,792.00,Demo Station,Placeholder date stripped,36.00
        ## CostCategories
        CostTypeID,Name
        1,Service
        2,Toll & Wash
        3,Insurance
        ## Costs
        CostTitle,Date,Odo,CostTypeID,Cost,Notes
        Engine Oil Change,2026-07-01,21400,1,1950.00,Routine oil service
        Engine Oil Change,2026-07-01,21400,1,1950.00,Duplicate row
        Oil Reminder Note,2011-01-01,0,1,0.00,Next change at 30000 km
        Easy Pass Top-up,2026-08-12,21600,2,500.00,Expressway
        Annual Insurance,2025-12-01,18500,3,15000.00,Past year policy
        ## Reminders
        Title,DueDate,DueOdo
        Next Oil Service,2027-01-01,31400
        ## FavStations
        Name,Lat,Lng
        Demo Station,13.75,100.50
        ## Prices
        FuelGrade,Price
        Gasohol 95,36.00
    """.trimIndent()

    @Test
    fun `parses all 7 sections, deduplicates, strips 2011-01-01, flags anomalies, and seeds schedules`() {
        val baseSchedules = MaintenancePresetCatalog.buildScheduleEntities(
            vehicleId = "veh_demo",
            fuelMode = VehicleFuelMode.HYBRID,
            year = 2026,
            currentOdoKm = 15000.0,
            seedDate = "2026-01-01",
        )

        val result = FuelioImporter.importCsv(
            csvContent = dummyFuelioCsv,
            vehicleId = "veh_demo",
            activeYear = 2026,
            existingSchedules = baseSchedules,
        )

        assertEquals(7, result.sectionsParsed.size)
        assertEquals(VehicleFuelMode.HYBRID, result.vehicleMeta.fuelMode)
        assertEquals(40.0, result.vehicleMeta.tankCapacityLiters, 0.01)

        // Separates 2025 archive vs 2026 active logs
        assertEquals(1, result.archiveFuelLogs.size)
        assertEquals(3, result.activeFuelLogs.size)
        assertEquals(1, result.archiveMaintenanceLogs.size)
        assertEquals(1, result.activeMaintenanceLogs.size) // duplicate removed!
        assertEquals(1, result.activeTollsOther.size)

        // Deduplicated cost, merged reminders (1 cost=0/odo=0 + 1 ## Reminders row), stripped 2011-01-01 (2 rows)
        assertEquals(1, result.deduplicatedCostCount)
        assertEquals(2, result.mergedReminderCount)
        assertEquals(2, result.stripped2011DatesCount)

        // Anomalies flagged: 18000 -> 21200 (+3200 km jump) and 21200 -> 21100 (decreasing ODO)
        assertTrue(result.anomalies.size >= 2)

        // Schedule seeded with Engine Oil 2026-07-01 @ 21400 km
        val oilSchedule = result.updatedSchedules.first { it.itemKey == "engine_oil" }
        assertEquals(21400.0, oilSchedule.lastDoneOdoKm, 0.01)
        assertEquals("2026-07-01", oilSchedule.lastDoneDate)
    }
}
