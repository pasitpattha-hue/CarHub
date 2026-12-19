package com.carhub.app

import com.carhub.app.ui.components.buildOdoCalibrationPreview
import com.carhub.app.ui.components.formatNumpadInitialValue
import com.carhub.app.ui.components.resolveNumpadDialogSizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
