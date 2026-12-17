package com.carhub.app.domain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DrivingAndThaiStationTest {

    @Test
    fun `computeSummary aggregates daily, weekly, monthly averages and chart buckets from trips`() {
        val today = LocalDate.of(2026, 12, 10)
        val trips = listOf(
            TripLogEntity(
                id = "t1",
                vehicleId = "v1",
                year = 2026,
                startTime = "2026-12-01T08:00:00",
                endTime = "2026-12-01T08:30:00",
                rawGpsKm = 20.0,
                obdDistanceKm = 0.0,
                adjustedOdoKm = 20.0,
                checkpointStart = 1000.0,
                checkpointEnd = 1020.0,
                triggerSource = TriggerSource.ANDROID_AUTO,
                updatedAt = "",
            ),
            TripLogEntity(
                id = "t2",
                vehicleId = "v1",
                year = 2026,
                startTime = "2026-12-10T09:00:00",
                endTime = "2026-12-10T09:45:00",
                rawGpsKm = 25.0,
                obdDistanceKm = 0.0,
                adjustedOdoKm = 25.0,
                checkpointStart = 1020.0,
                checkpointEnd = 1045.0,
                triggerSource = TriggerSource.BT_STEREO,
                updatedAt = "",
            ),
        )

        val stats = DrivingAnalyticsEngine.computeSummary(
            trips = trips,
            fuelLogs = emptyList(),
            activeTripKm = 5.0,
            today = today,
        )

        // 20 + 25 + 5 = 50 km across 10 days (Dec 1..Dec 10) -> 5.0 km/day
        assertEquals(50.0, stats.totalKm, 0.01)
        assertEquals(5.0, stats.avgKmPerDay, 0.01)
        assertTrue(stats.avgKmPerWeek > 30.0)
        assertTrue(stats.avgKmPerMonth >= 50.0)
        assertEquals(7, stats.dailyPoints.size)
        assertEquals(4, stats.weeklyPoints.size)
        assertEquals(6, stats.monthlyPoints.size)
        assertEquals(30.0, stats.dailyPoints.last().km, 0.01)
    }

    @Test
    fun `computeSummary falls back to fuel log odo deltas when trips are empty`() {
        val today = LocalDate.of(2026, 12, 10)
        val fuels = listOf(
            FuelLogEntity("f1", "v1", 2026, "2026-12-01", 10000.0, 20.0, 35.0, 700.0, true, 3.0, 10.0, updatedAt = ""),
            FuelLogEntity("f2", "v1", 2026, "2026-12-10", 10300.0, 20.0, 35.0, 700.0, true, 3.0, 10.0, updatedAt = ""),
        )

        val stats = DrivingAnalyticsEngine.computeSummary(
            trips = emptyList(),
            fuelLogs = fuels,
            activeTripKm = 0.0,
            today = today,
        )

        assertEquals(300.0, stats.totalKm, 0.01)
        assertEquals(30.0, stats.avgKmPerDay, 0.01)
    }

    @Test
    fun `computeSummary filters legacy 0-to-high-ODO spike trips and fuel jumps`() {
        val today = LocalDate.of(2026, 12, 18)
        val tripsWithSpike = listOf(
            TripLogEntity(
                id = "trip_unlogged_spike",
                vehicleId = "v1",
                year = 2026,
                startTime = "2026-12-18T07:00:00",
                endTime = "2026-12-18T07:00:00",
                rawGpsKm = 0.0,
                obdDistanceKm = 0.0,
                adjustedOdoKm = 240042.0,
                scaleFactor = 1.0,
                checkpointStart = 0.0,
                checkpointEnd = 240042.0,
                triggerSource = TriggerSource.UNLOGGED_BUCKET,
                isReconciled = true,
                isUnloggedBucket = true,
                updatedAt = "",
            ),
            TripLogEntity(
                id = "t_real",
                vehicleId = "v1",
                year = 2026,
                startTime = "2026-12-18T09:00:00",
                endTime = "2026-12-18T09:45:00",
                rawGpsKm = 38.0,
                obdDistanceKm = 0.0,
                adjustedOdoKm = 38.0,
                scaleFactor = 1.0,
                checkpointStart = 240042.0,
                checkpointEnd = 240080.0,
                triggerSource = TriggerSource.ANDROID_AUTO,
                isReconciled = true,
                updatedAt = "",
            ),
        )

        val tripStats = DrivingAnalyticsEngine.computeSummary(
            trips = tripsWithSpike,
            fuelLogs = emptyList(),
            today = today,
            initialOdoKm = 240042.0,
        )
        assertEquals(38.0, tripStats.totalKm, 0.01)
        assertEquals(38.0, tripStats.dailyPoints.last().km, 0.01)
        assertEquals(240042.0, tripStats.initialOdoKm, 0.01)

        val fuelWithZeroBaseline = listOf(
            FuelLogEntity("f0", "v1", 2026, "2026-12-10", 0.0, 20.0, 35.0, 700.0, true, 3.0, 10.0, updatedAt = ""),
            FuelLogEntity("f1", "v1", 2026, "2026-12-12", 240000.0, 25.0, 35.0, 875.0, true, 3.0, 10.0, updatedAt = ""),
            FuelLogEntity("f2", "v1", 2026, "2026-12-18", 240038.0, 3.0, 35.0, 105.0, true, 3.0, 10.0, updatedAt = ""),
        )
        val fuelStats = DrivingAnalyticsEngine.computeSummary(
            trips = emptyList(),
            fuelLogs = fuelWithZeroBaseline,
            today = today,
            initialOdoKm = 240000.0,
        )
        assertEquals(38.0, fuelStats.totalKm, 0.01)
    }

    @Test
    fun `matchBrandFromText resolves Thai and English station names`() {
        assertEquals(ThaiStationBrand.PTT, ThaiFuelStationCatalog.matchBrandFromText("สถานีบริการน้ำมัน ปตท. พระราม 9"))
        assertEquals(ThaiStationBrand.PTT, ThaiFuelStationCatalog.matchBrandFromText("PTT Station Bangna"))
        assertEquals(ThaiStationBrand.BANGCHAK, ThaiFuelStationCatalog.matchBrandFromText("บางจาก สาขาสุขุมวิท"))
        assertEquals(ThaiStationBrand.BANGCHAK, ThaiFuelStationCatalog.matchBrandFromText("Esso Service Station"))
        assertEquals(ThaiStationBrand.SHELL, ThaiFuelStationCatalog.matchBrandFromText("เชลล์ Shell V-Power"))
        assertEquals(ThaiStationBrand.CALTEX, ThaiFuelStationCatalog.matchBrandFromText("คาลเท็กซ์ Caltex"))
        assertEquals(ThaiStationBrand.PT, ThaiFuelStationCatalog.matchBrandFromText("PT Station MAX"))
        assertEquals(ThaiStationBrand.SUSCO, ThaiFuelStationCatalog.matchBrandFromText("ซัสโก้ Susco"))
        assertEquals(ThaiStationBrand.EV_STATION, ThaiFuelStationCatalog.matchBrandFromText("EV Station PluZ"))
    }

    @Test
    fun `gradesFor returns brand-specific Gasoline vs Diesel vs EV grades`() {
        val shellGas = ThaiFuelStationCatalog.gradesFor(ThaiStationBrand.SHELL, VehicleFuelMode.GASOLINE)
        assertTrue(shellGas.any { it.contains("V-Power") })

        val bangchakDiesel = ThaiFuelStationCatalog.gradesFor(ThaiStationBrand.BANGCHAK, VehicleFuelMode.DIESEL)
        assertTrue(bangchakDiesel.any { it.contains("Hi Premium Diesel") })

        val evGrades = ThaiFuelStationCatalog.gradesFor(ThaiStationBrand.EV_STATION, VehicleFuelMode.EV)
        assertTrue(evGrades.any { it.contains("DC Fast") })
    }

    @Test
    fun `parseOverpassStationsJson parses OSM nodes and ways and sorts nearest first`() {
        val sampleJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1,
                  "lat": 13.7600,
                  "lon": 100.5050,
                  "tags": { "amenity": "fuel", "name": "เชลล์ วิภาวดี", "brand": "Shell" }
                },
                {
                  "type": "way",
                  "id": 2,
                  "center": { "lat": 13.7564, "lon": 100.5019 },
                  "tags": { "amenity": "fuel", "name:th": "ปตท. ราชดำเนิน", "brand": "PTT" }
                }
              ]
            }
        """.trimIndent()

        val list = ThaiFuelStationCatalog.parseOverpassStationsJson(sampleJson, 13.7563, 100.5018)
        assertEquals(2, list.size)
        assertEquals(ThaiStationBrand.PTT, list.first().brand)
        assertEquals("ปตท. ราชดำเนิน", list.first().displayName)
        assertEquals(ThaiStationBrand.SHELL, list[1].brand)
    }
}
