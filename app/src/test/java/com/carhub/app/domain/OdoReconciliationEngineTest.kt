package com.carhub.app.domain

import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OdoReconciliationEngineTest {

    @Test
    fun `proportional scaling allocates 100 percent of delta ODO across pending trips`() {
        val pending = listOf(
            TripLogEntity("t1", "v1", 2026, "2026-11-01T08:00", "2026-11-01T08:30", 10.0, 0.0, 10.0, 1.0, 0.0, 0.0, TriggerSource.BT_STEREO, isReconciled = false, updatedAt = ""),
            TripLogEntity("t2", "v1", 2026, "2026-11-02T08:00", "2026-11-02T08:30", 20.0, 0.0, 20.0, 1.0, 0.0, 0.0, TriggerSource.BT_STEREO, isReconciled = false, updatedAt = ""),
            TripLogEntity("t3", "v1", 2026, "2026-11-03T08:00", "2026-11-03T08:30", 20.0, 0.0, 20.0, 1.0, 0.0, 0.0, TriggerSource.BT_STEREO, isReconciled = false, updatedAt = ""),
        )
        // ΣG = 50.0 km, ΔODO = 55.0 km -> scaleFactor = 1.1
        val result = OdoReconciliationEngine.reconcile(
            vehicleId = "v1",
            year = 2026,
            lastConfirmedOdoKm = 10000.0,
            newConfirmedOdoKm = 10055.0,
            pendingTrips = pending,
            timestampIso = "2026-11-04T09:00:00Z",
        )
        assertEquals(55.0, result.deltaOdoKm, 0.001)
        assertEquals(1.1, result.scaleFactor, 0.0001)
        assertEquals(3, result.reconciledTrips.size)
        assertEquals(11.0, result.reconciledTrips[0].adjustedOdoKm, 0.001)
        assertEquals(22.0, result.reconciledTrips[1].adjustedOdoKm, 0.001)
        assertEquals(22.0, result.reconciledTrips[2].adjustedOdoKm, 0.001)
        assertEquals(55.0, result.reconciledTrips.sumOf { it.adjustedOdoKm }, 0.001)
        assertEquals(10000.0, result.reconciledTrips[0].checkpointStart, 0.001)
        assertEquals(10055.0, result.reconciledTrips[2].checkpointEnd, 0.001)
        assertTrue(result.reconciledTrips.all { it.isReconciled })
    }

    @Test
    fun `unlogged bucket is created when sum of pending GPS is zero`() {
        val result = OdoReconciliationEngine.reconcile(
            vehicleId = "v1",
            year = 2026,
            lastConfirmedOdoKm = 20000.0,
            newConfirmedOdoKm = 20125.5,
            pendingTrips = emptyList(),
            timestampIso = "2026-11-05T10:00:00Z",
        )
        assertEquals(1, result.reconciledTrips.size)
        val bucket = result.reconciledTrips.first()
        assertTrue(bucket.isUnloggedBucket)
        assertEquals(TriggerSource.UNLOGGED_BUCKET, bucket.triggerSource)
        assertEquals(0.0, bucket.rawGpsKm, 0.001)
        assertEquals(125.5, bucket.adjustedOdoKm, 0.001)
        assertEquals(20000.0, bucket.checkpointStart, 0.001)
        assertEquals(20125.5, bucket.checkpointEnd, 0.001)
    }

    @Test
    fun `sanity guard detects decreasing odo, excessive jump, and unrealistic efficiency`() {
        val decreasing = OdoSanityGuard.validate(lastOdoKm = 15000.0, newOdoKm = 14950.0)
        assertTrue(decreasing.any { it.code == "DECREASING_ODO" && it.severity == "ERROR" })

        val bigJump = OdoSanityGuard.validate(lastOdoKm = 15000.0, newOdoKm = 18000.0)
        assertTrue(bigJump.any { it.code == "EXCESSIVE_JUMP" })

        val tooHighKmL = OdoSanityGuard.validate(15000.0, 15500.0, VehicleFuelMode.GASOLINE, kmPerUnit = 45.0)
        assertTrue(tooHighKmL.any { it.code == "UNREALISTIC_EFFICIENCY" })

        val tooLowKmL = OdoSanityGuard.validate(15000.0, 15050.0, VehicleFuelMode.GASOLINE, kmPerUnit = 2.5)
        assertTrue(tooLowKmL.any { it.code == "UNREALISTIC_EFFICIENCY" })
    }

    @Test
    fun `computeCalibratedOdoRatio learns GPS to ODO scale ratio and estimates adjusted distance`() {
        // First calibration from default 1.0 adopts segment scale factor (e.g. 1.06)
        val firstRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
            previousRatio = 1.0,
            segmentScaleFactor = 1.06,
            sumRawGpsKm = 25.0,
        )
        assertEquals(1.06, firstRatio, 0.0001)

        // Subsequent drive blends smoothly using distance-weighted EMA
        val secondRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
            previousRatio = firstRatio,
            segmentScaleFactor = 1.02,
            sumRawGpsKm = 25.0, // alpha = 0.50 -> (1.06 + 1.02) / 2 = 1.04
        )
        assertEquals(1.04, secondRatio, 0.0001)

        // Live trip estimated distance uses learned ratio
        val estimatedKm = OdoReconciliationEngine.estimateAdjustedDistanceKm(
            rawGpsKm = 10.0,
            obdDistanceKm = 0.0,
            odoScaleRatio = secondRatio,
        )
        assertEquals(10.4, estimatedKm, 0.001)
    }

    @Test
    fun `first ODO confirmation from zero anchors initialOdoKm without chart spike`() {
        // Case A: zero pending GPS trips, confirming real dashboard ODO (e.g. 240042 km)
        val anchorOnly = OdoReconciliationEngine.reconcile(
            vehicleId = "v1",
            year = 2026,
            lastConfirmedOdoKm = 0.0,
            newConfirmedOdoKm = 240042.0,
            pendingTrips = emptyList(),
            timestampIso = "2026-12-18T08:00:00Z",
        )
        assertEquals(240042.0, anchorOnly.inferredInitialOdoKm ?: 0.0, 0.01)
        assertEquals(0.0, anchorOnly.deltaOdoKm, 0.01)
        assertTrue(anchorOnly.reconciledTrips.isEmpty())
        assertTrue(anchorOnly.sanityIssues.isEmpty())

        // Case B: one pending 12.5 km GPS trip before user first enters 240012.5 km dashboard ODO
        val pendingTrip = TripLogEntity(
            id = "t_first",
            vehicleId = "v1",
            year = 2026,
            startTime = "2026-12-18T08:00",
            endTime = "2026-12-18T08:20",
            rawGpsKm = 12.5,
            obdDistanceKm = 0.0,
            adjustedOdoKm = 12.5,
            scaleFactor = 1.0,
            checkpointStart = 0.0,
            checkpointEnd = 0.0,
            triggerSource = TriggerSource.BT_STEREO,
            isReconciled = false,
            updatedAt = "",
        )
        val rebased = OdoReconciliationEngine.reconcile(
            vehicleId = "v1",
            year = 2026,
            lastConfirmedOdoKm = 0.0,
            newConfirmedOdoKm = 240012.5,
            pendingTrips = listOf(pendingTrip),
            timestampIso = "2026-12-18T09:00:00Z",
        )
        assertEquals(240000.0, rebased.inferredInitialOdoKm ?: 0.0, 0.01)
        assertEquals(12.5, rebased.deltaOdoKm, 0.01)
        assertEquals(1.0, rebased.scaleFactor, 0.0001)
        assertEquals(1, rebased.reconciledTrips.size)
        assertEquals(12.5, rebased.reconciledTrips[0].adjustedOdoKm, 0.01)
        assertEquals(240000.0, rebased.reconciledTrips[0].checkpointStart, 0.01)
        assertEquals(240012.5, rebased.reconciledTrips[0].checkpointEnd, 0.01)

        // Case C: brand-new showroom car driving 15 km and confirming 16 km scales normally
        val showroomTrip = pendingTrip.copy(id = "t_newcar", rawGpsKm = 15.0, adjustedOdoKm = 15.0)
        val showroom = OdoReconciliationEngine.reconcile(
            vehicleId = "v1",
            year = 2026,
            lastConfirmedOdoKm = 0.0,
            newConfirmedOdoKm = 16.0,
            pendingTrips = listOf(showroomTrip),
            timestampIso = "2026-12-18T10:00:00Z",
        )
        assertEquals(null, showroom.inferredInitialOdoKm)
        assertEquals(16.0, showroom.reconciledTrips[0].adjustedOdoKm, 0.01)
        assertEquals(1.0667, showroom.scaleFactor, 0.0001)
    }
}
