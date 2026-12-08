package com.carhub.app.domain

import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.model.TriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingAndYearlyRolloverTest {

    @Test
    fun `geofence suppresses notification inside Home or Work radius and enables outside`() {
        val fences = SeedFixtures.demoGeofences()
        // Inside Home (13.7563, 100.5018)
        val atHome = ParkingAndGeofenceEngine.evaluateAutoSaveParking(
            id = "p_home",
            vehicleId = SeedFixtures.DEMO_VEHICLE_ID,
            year = 2026,
            lat = 13.7565,
            lng = 100.5019,
            geofences = fences,
            triggerSource = TriggerSource.BT_STEREO,
            savedAtIso = "2026-12-01T19:00:00Z",
        )
        assertFalse(atHome.shouldNotifyUser)
        assertTrue(atHome.parkingLog.suppressedByGeofence)

        // Outside at shopping mall (13.7465, 100.5347)
        val atMall = ParkingAndGeofenceEngine.evaluateAutoSaveParking(
            id = "p_mall",
            vehicleId = SeedFixtures.DEMO_VEHICLE_ID,
            year = 2026,
            lat = 13.7465,
            lng = 100.5347,
            geofences = fences,
            triggerSource = TriggerSource.BT_STEREO,
            savedAtIso = "2026-12-01T14:00:00Z",
        )
        assertTrue(atMall.shouldNotifyUser)
        assertFalse(atMall.parkingLog.suppressedByGeofence)
        assertTrue(atMall.walkingNavigationUri.contains("travelmode=walking"))
    }

    @Test
    fun `yearly rollover carries vehicles, schedules, geofences, emergency docs into YYYY_CarHub`() {
        val vehicles = SeedFixtures.demoVehicles(2026)
        val schedules = SeedFixtures.demoSchedules(2026)
        val geofences = SeedFixtures.demoGeofences()
        val docs = SeedFixtures.demoEmergencyDocs()

        val rollover = YearlyRolloverManager.buildRolloverPackage(
            fromYear = 2026,
            toYear = 2027,
            vehicles = vehicles,
            schedules = schedules,
            geofences = geofences,
            emergencyDocs = docs,
            pendingTripsKmByVehicle = mapOf(SeedFixtures.DEMO_VEHICLE_ID to 45.0),
            rolloverTimestampIso = "2027-01-01T00:00:00Z",
        )

        assertEquals("2027_CarHub", rollover.sheetName)
        assertEquals(vehicles.size, rollover.carriedVehicles.size)
        val carriedPrimary = rollover.carriedVehicles.first { it.isPrimary }
        assertEquals(2027, carriedPrimary.year)
        assertEquals(24500.0, carriedPrimary.currentOdoKm, 0.01)
        assertEquals(24500.0, carriedPrimary.lastConfirmedOdoKm, 0.01)
        assertEquals(schedules.size, rollover.carriedSchedules.size)
        assertTrue(rollover.carriedSchedules.all { it.year == 2027 })
        assertEquals(geofences.size, rollover.carriedGeofences.size)
        assertEquals(docs.size, rollover.carriedEmergencyDocs.size)
    }
}
