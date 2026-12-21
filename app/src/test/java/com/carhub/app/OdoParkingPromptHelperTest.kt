package com.carhub.app

import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.service.ActiveDriveSnapshot
import com.carhub.app.service.HomeArrivalOdoPrompter
import com.carhub.app.ui.components.buildOdoCalibrationPreview
import com.carhub.app.ui.components.formatNumpadInitialValue
import com.carhub.app.ui.components.resolveNumpadDialogSizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OdoParkingPromptHelperTest {

    @Test
    fun `formatNumpadInitialValue formats whole and decimal ODO values cleanly`() {
        assertEquals("240042", formatNumpadInitialValue(240042.0))
        assertEquals("240042.5", formatNumpadInitialValue(240042.5))
        assertEquals("240042.25", formatNumpadInitialValue(240042.25))
    }

    @Test
    fun `buildOdoCalibrationPreview computes GPS ratio when pending GPS distance is present`() {
        val preview = buildOdoCalibrationPreview(
            typedOdoKm = 10022.0,
            lastConfirmedOdoKm = 10000.0,
            previousRatio = 1.0,
            pendingRawKm = 20.0,
            isAfterParking = true,
        )
        assertTrue("Expected ratio preview, got: $preview", preview.contains("ปรับ GPS Ratio เป็น ×"))
        assertTrue("Expected delta +22.00 km, got: $preview", preview.contains("Δ +22.00 km"))
    }

    @Test
    fun `buildOdoCalibrationPreview shows upward and downward delta when parking without pending GPS`() {
        val upward = buildOdoCalibrationPreview(
            typedOdoKm = 10005.0,
            lastConfirmedOdoKm = 10000.0,
            previousRatio = 1.05,
            pendingRawKm = 0.0,
            isAfterParking = true,
        )
        assertTrue(upward.contains("+5.00 km"))
        assertTrue(upward.contains("10000.00 km"))

        val downward = buildOdoCalibrationPreview(
            typedOdoKm = 9998.0,
            lastConfirmedOdoKm = 10000.0,
            previousRatio = 1.05,
            pendingRawKm = 0.0,
            isAfterParking = true,
        )
        assertTrue(downward.contains("-2.00 km"))
    }

    @Test
    fun `buildOdoCalibrationPreview reports unchanged ODO after parking and fallback for manual mode`() {
        val unchanged = buildOdoCalibrationPreview(
            typedOdoKm = 10000.0,
            lastConfirmedOdoKm = 10000.0,
            previousRatio = 1.0,
            pendingRawKm = 0.0,
            isAfterParking = true,
        )
        assertTrue(unchanged.contains("เท่ากับไมล์ยืนยันล่าสุด (10000.00 km)"))

        val fallback = buildOdoCalibrationPreview(
            typedOdoKm = null,
            lastConfirmedOdoKm = 10000.0,
            previousRatio = 1.0,
            pendingRawKm = 0.0,
            isAfterParking = false,
        )
        assertEquals("ไมล์ยืนยันล่าสุด 10000.00 km", fallback)
    }

    @Test
    fun `resolveNumpadDialogSizing adapts for large head unit, minimum window, and short split screen`() {
        val large = resolveNumpadDialogSizing(
            availableWidthDp = 960,
            availableHeightDp = 600,
            preferWide = true,
        )
        assertTrue(large.useSideBySide)
        assertFalse(large.isCompact)
        assertFalse(large.isUltraCompact)
        assertEquals(56, large.keyHeightDp)

        val minimum = resolveNumpadDialogSizing(
            availableWidthDp = 300,
            availableHeightDp = 360,
            preferWide = false,
        )
        assertFalse(minimum.useSideBySide)
        assertTrue(minimum.isCompact)
        assertTrue(minimum.isUltraCompact)
        assertEquals(40, minimum.keyHeightDp)
        assertEquals(44, minimum.actionButtonHeightDp)

        val shortWide = resolveNumpadDialogSizing(
            availableWidthDp = 560,
            availableHeightDp = 380,
            preferWide = false,
        )
        assertTrue(shortWide.useSideBySide)
        assertTrue(shortWide.isUltraCompact)
    }

    @Test
    fun `buildActiveTripSegmentIfNeeded folds live segment only when valid and non-duplicate`() {
        val vehicle = VehicleEntity(
            id = "v1",
            year = 2026,
            name = "Demo Car",
            plateNumber = "DEMO-001",
            makeModel = "Demo Sedan",
            fuelMode = VehicleFuelMode.GASOLINE,
            currentOdoKm = 10000.0,
            lastConfirmedOdoKm = 10000.0,
            tankCapacityLiters = 50.0,
            odoScaleRatio = 1.05,
            updatedAt = "2026-12-21T00:00:00Z",
        )
        val live = ActiveDriveSnapshot(
            isRecording = true,
            vehicleId = "v1",
            vehicleName = "Demo Car",
            activeTriggers = setOf(TriggerSource.MANUAL),
            rawGpsKm = 12.4,
            estimatedOdoKmDelta = 13.02,
            odoScaleRatio = 1.05,
            startedAtIso = "2026-12-21T08:00:00Z",
            sessionResetId = 2L,
        )

        val folded = HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
            vehicle = vehicle,
            activeDrive = live,
            pendingTrips = emptyList(),
            nowIso = "2026-12-21T08:30:00Z",
        )
        assertNotNull(folded)
        assertEquals(12.4, folded!!.rawGpsKm, 0.001)
        assertEquals(13.02, folded.adjustedOdoKm, 0.001)
        assertFalse(folded.isReconciled)

        assertNull(
            HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
                vehicle = vehicle,
                activeDrive = live.copy(isRecording = false),
                pendingTrips = emptyList(),
                nowIso = "2026-12-21T08:30:00Z",
            )
        )
        assertNull(
            HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
                vehicle = vehicle,
                activeDrive = live.copy(vehicleId = "v2"),
                pendingTrips = emptyList(),
                nowIso = "2026-12-21T08:30:00Z",
            )
        )
        assertNull(
            HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
                vehicle = vehicle,
                activeDrive = live.copy(rawGpsKm = 0.04),
                pendingTrips = emptyList(),
                nowIso = "2026-12-21T08:30:00Z",
            )
        )
        val duplicateTrip = TripLogEntity(
            id = "t_dup",
            vehicleId = "v1",
            year = 2026,
            startTime = "2026-12-21T08:00:00Z",
            endTime = "2026-12-21T08:25:00Z",
            rawGpsKm = 12.0,
            obdDistanceKm = 0.0,
            adjustedOdoKm = 12.6,
            scaleFactor = 1.05,
            checkpointStart = 10000.0,
            checkpointEnd = 10012.6,
            triggerSource = TriggerSource.MANUAL,
            isReconciled = false,
            updatedAt = "2026-12-21T08:25:00Z",
        )
        assertNull(
            HomeArrivalOdoPrompter.buildActiveTripSegmentIfNeeded(
                vehicle = vehicle,
                activeDrive = live,
                pendingTrips = listOf(duplicateTrip),
                nowIso = "2026-12-21T08:30:00Z",
            )
        )
    }
}
