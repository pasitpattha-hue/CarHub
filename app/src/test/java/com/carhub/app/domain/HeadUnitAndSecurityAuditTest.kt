package com.carhub.app.domain

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.CarHubConverters
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.local.TripLogEntity
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.service.ActiveTripCheckpoint
import com.carhub.app.service.BluetoothCarReceiver
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.CarHubNotificationActionReceiver
import com.carhub.app.service.CarTripForegroundService
import com.carhub.app.service.DriveTriggerLauncher
import com.carhub.app.service.HeadUnitDisplayMode
import com.carhub.app.service.HeadUnitRailSide
import com.carhub.app.service.HomeArrivalOdoPrompter
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.ParkingAutoSaver
import com.carhub.app.service.TriggerEvent
import com.carhub.app.ui.adaptive.CarHubLayoutClass
import com.carhub.app.ui.adaptive.resolveCarHubWindowSpec
import com.carhub.app.ui.components.BRAVE_BROWSER_PACKAGES
import com.carhub.app.ui.components.FALLBACK_BROWSER_PACKAGES
import com.carhub.app.ui.components.SPOTIFY_PACKAGES
import com.carhub.app.ui.components.YOUTUBE_PACKAGES
import com.carhub.app.ui.components.YT_MUSIC_PACKAGES
import com.carhub.app.ui.components.buildPreferredBrowserUrlIntent
import com.carhub.app.ui.components.computeBearingDegrees
import com.carhub.app.ui.components.hasLocationPermission
import com.carhub.app.ui.components.isValidCoordinate
import com.carhub.app.ui.components.requiredGpsPermissions
import com.carhub.app.ui.components.resolveFirstLaunchIntentForPackages
import com.carhub.app.ui.components.resolvePreferredBrowserPackage
import com.carhub.app.ui.components.smoothHeadingDegrees
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HeadUnitAndSecurityAuditTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CarHubAutomationPrefs.setActiveTripCheckpoint(context, null)
    }

    @Test
    fun `resolveCarHubWindowSpec adapts to wide head unit 2000x1200 across DPIs, split-screen, and phone`() {
        // 2000x1200 at 240, 280, 320, 400 dpi -> all must resolve to HEAD_UNIT_WIDE with 28dp right-edge safe margin
        val dpiDimensions = listOf(
            1333 to 800,
            1143 to 686,
            1000 to 600,
            800 to 480,
        )
        dpiDimensions.forEach { (w, h) ->
            val spec = resolveCarHubWindowSpec(
                widthDp = w,
                heightDp = h,
                isCarUiMode = false,
                displayMode = HeadUnitDisplayMode.AUTO,
                railSide = HeadUnitRailSide.LEFT,
                avoidRightOverlays = true,
            )
            assertEquals("Expected HEAD_UNIT_WIDE for ${w}x$h", CarHubLayoutClass.HEAD_UNIT_WIDE, spec.layoutClass)
            assertTrue(spec.isTwoPane)
            assertTrue(spec.useSideRail)
            assertTrue(spec.isAutomotiveSizing)
            assertEquals(HeadUnitRailSide.LEFT, spec.railSide)
            assertEquals(28, spec.rightOverlaySafePaddingDp)
            assertEquals(56, spec.minTouchHeightDp)
        }

        // Default RHD layout places Navigation Rail on the RIGHT closest to the driver
        val rhdDefaultSpec = resolveCarHubWindowSpec(
            widthDp = 1000,
            heightDp = 600,
            displayMode = HeadUnitDisplayMode.AUTO,
        )
        assertEquals(CarHubLayoutClass.HEAD_UNIT_WIDE, rhdDefaultSpec.layoutClass)
        assertEquals(HeadUnitRailSide.RIGHT, rhdDefaultSpec.railSide)

        // 50/50 Split-screen on 2000x1200 (approx 1000x1200 px -> 500x600 dp or 666x800 dp)
        val splitSpec = resolveCarHubWindowSpec(
            widthDp = 500,
            heightDp = 600,
            isCarUiMode = false,
            displayMode = HeadUnitDisplayMode.AUTO,
        )
        assertEquals(CarHubLayoutClass.HEAD_UNIT_SPLIT, splitSpec.layoutClass)
        assertFalse(splitSpec.isTwoPane)
        assertTrue(splitSpec.isAutomotiveSizing)
        assertEquals(0, splitSpec.rightOverlaySafePaddingDp)
        assertEquals(56, splitSpec.minTouchHeightDp)

        // Regular smartphone portrait
        val phoneSpec = resolveCarHubWindowSpec(
            widthDp = 390,
            heightDp = 844,
            isCarUiMode = false,
            displayMode = HeadUnitDisplayMode.AUTO,
        )
        assertEquals(CarHubLayoutClass.PHONE_PORTRAIT, phoneSpec.layoutClass)
        assertFalse(phoneSpec.isAutomotiveSizing)
        assertEquals(48, phoneSpec.minTouchHeightDp)

        // Forced HEAD_UNIT mode on compact width -> HEAD_UNIT_SPLIT; forced PHONE on wide -> PHONE_PORTRAIT
        val forcedHeadUnit = resolveCarHubWindowSpec(
            widthDp = 412,
            heightDp = 892,
            displayMode = HeadUnitDisplayMode.HEAD_UNIT,
        )
        assertEquals(CarHubLayoutClass.HEAD_UNIT_SPLIT, forcedHeadUnit.layoutClass)

        val forcedPhone = resolveCarHubWindowSpec(
            widthDp = 1143,
            heightDp = 686,
            displayMode = HeadUnitDisplayMode.PHONE,
        )
        assertEquals(CarHubLayoutClass.PHONE_PORTRAIT, forcedPhone.layoutClass)
    }

    @Test
    fun `ActiveTripCheckpoint round-trips cleanly and TriggerSource HEAD_UNIT converter is safe`() {
        val cp = ActiveTripCheckpoint(
            vehicleId = "veh_1",
            vehicleName = "Daily Sedan",
            tripStartIso = "2026-12-13T12:00:00Z",
            startedAtEpochMs = 1_797_138_000_000L,
            rawGpsKm = 14.35,
            odoScaleRatio = 1.0125,
            baselineOdoKm = 42000.0,
            lastLat = 13.7563,
            lastLng = 100.5018,
            triggerSource = TriggerSource.HEAD_UNIT,
            updatedAtMs = 1_797_138_900_000L,
        )
        CarHubAutomationPrefs.setActiveTripCheckpoint(context, cp)
        val restored = CarHubAutomationPrefs.getActiveTripCheckpoint(context)
        assertNotNull(restored)
        assertEquals("veh_1", restored!!.vehicleId)
        assertEquals(14.35, restored.rawGpsKm, 0.001)
        assertEquals(TriggerSource.HEAD_UNIT, restored.triggerSource)

        CarHubAutomationPrefs.setActiveTripCheckpoint(context, null)
        assertNull(CarHubAutomationPrefs.getActiveTripCheckpoint(context))

        val converters = CarHubConverters()
        assertEquals("HEAD_UNIT", converters.fromTriggerSource(TriggerSource.HEAD_UNIT))
        assertEquals(TriggerSource.HEAD_UNIT, converters.toTriggerSource("HEAD_UNIT"))
        assertEquals(TriggerSource.MANUAL, converters.toTriggerSource("UNKNOWN_FUTURE_TRIGGER"))

        val (t1, done1) = LiveDriveBus.resolveNextActiveTriggers(emptySet(), TriggerEvent.Start(TriggerSource.HEAD_UNIT))
        assertEquals(setOf(TriggerSource.HEAD_UNIT), t1)
        assertFalse(done1)
        val (t2, done2) = LiveDriveBus.resolveNextActiveTriggers(t1, TriggerEvent.End(TriggerSource.HEAD_UNIT))
        assertTrue(t2.isEmpty())
        assertTrue(done2)
    }

    @Test
    fun `CarHubNotificationActionReceiver handles internal parking timer while BluetoothCarReceiver ignores spoofed actions`() = runTest {
        val db = CarHubDatabase.getInstance(context)
        val dao = db.carHubDao()
        val year = LocalDate.now().year
        val spotId = "park_audit_test_1"
        dao.deactivateAllParkingSpots()
        dao.upsertParkingLog(
            ParkingLogEntity(
                id = spotId,
                vehicleId = "veh_audit",
                year = year,
                lat = 13.75,
                lng = 100.50,
                floorZonePillar = "B2",
                timerMinutes = 0,
                timerExpiresAtMs = null,
                triggerSource = TriggerSource.MANUAL,
                isActive = true,
                savedAt = "2026-12-13T12:00:00Z",
                updatedAt = "2026-12-13T12:00:00Z",
            )
        )

        // Spoofed internal actions sent to BluetoothCarReceiver must do nothing
        val btReceiver = BluetoothCarReceiver()
        btReceiver.onReceive(
            context,
            Intent(HomeArrivalOdoPrompter.ACTION_SUBMIT_HOME_ODO).apply {
                putExtra(HomeArrivalOdoPrompter.EXTRA_VEHICLE_ID, "veh_audit")
            },
        )
        btReceiver.onReceive(
            context,
            Intent(ParkingAutoSaver.ACTION_START_TIMER).apply {
                putExtra(ParkingAutoSaver.EXTRA_PARKING_ID, spotId)
            },
        )
        val unchangedSpot = dao.getActiveParkingSpot()
        assertEquals(0, unchangedSpot?.timerMinutes)

        // Internal CarHubNotificationActionReceiver executes ACTION_START_TIMER properly
        val internalReceiver = CarHubNotificationActionReceiver()
        internalReceiver.onReceive(
            context,
            Intent(ParkingAutoSaver.ACTION_START_TIMER).apply {
                putExtra(ParkingAutoSaver.EXTRA_PARKING_ID, spotId)
            },
        )
        // Wait briefly for the IO coroutine inside onReceive to complete
        val deadline = System.currentTimeMillis() + 3000L
        var updatedTimer = 0
        while (System.currentTimeMillis() < deadline) {
            updatedTimer = dao.getActiveParkingSpot()?.timerMinutes ?: 0
            if (updatedTimer == 120) break
            Thread.sleep(50L)
        }
        assertEquals(120, updatedTimer)
    }

    @Test
    fun `DriveTriggerLauncher refuses to start foreground service without location permission on API 34+`() {
        assertFalse(hasLocationPermission(context))
        assertEquals(0, CarTripForegroundService.computePermittedForegroundServiceType(context))
        assertFalse(CarTripForegroundService.canStartForegroundTripService(context))

        val launched = DriveTriggerLauncher.startTripForTrigger(
            context = context,
            vehicleId = "veh_audit",
            triggerSource = TriggerSource.MANUAL,
        )
        assertFalse(launched)
    }

    @Test
    fun `GPS coordinate guard rejects null-island 0,0 and requiredGpsPermissions covers Android 13+`() {
        assertFalse(isValidCoordinate(0.0, 0.0))
        assertFalse(isValidCoordinate(Double.NaN, 100.5))
        assertFalse(isValidCoordinate(95.0, 100.5))
        assertTrue(isValidCoordinate(13.7563, 100.5018))

        val perms = requiredGpsPermissions().toSet()
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in perms)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in perms)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(Manifest.permission.POST_NOTIFICATIONS in perms)
        }
    }

    @Test
    fun `heading math computes cardinal bearings and smooths cleanly across 350 to 10 degrees North`() {
        val north = computeBearingDegrees(13.7500, 100.5000, 13.7600, 100.5000)
        val east = computeBearingDegrees(13.7500, 100.5000, 13.7500, 100.5100)
        val south = computeBearingDegrees(13.7600, 100.5000, 13.7500, 100.5000)
        val west = computeBearingDegrees(13.7500, 100.5100, 13.7500, 100.5000)

        assertTrue("Expected ~0° North, got $north", north < 2f || north > 358f)
        assertEquals(90f, east, 2f)
        assertEquals(180f, south, 2f)
        assertEquals(270f, west, 2f)

        // Crossing 350° -> 10° with alpha=0.5 must land right on 0° (NOT 180°)
        val crossNorth = smoothHeadingDegrees(350f, 10f, alpha = 0.5f)
        assertTrue("Expected ~0°, got $crossNorth", crossNorth < 1f || crossNorth > 359f)

        val ccwCross = smoothHeadingDegrees(10f, 350f, alpha = 0.5f)
        assertTrue("Expected ~0°, got $ccwCross", ccwCross < 1f || ccwCross > 359f)
    }

    @Test
    fun `HeadUnit auto-trip defaults enabled for while-using-app startup`() {
        assertTrue(CarHubAutomationPrefs.isAutoTripOnHeadUnitBoot(context))
    }

    @Test
    fun `CloudSync LWW handles ISO fractional timestamps and deduplicates simultaneous car + phone trips`() {
        // 1. ISO fractional seconds comparison: .999Z is newer than :00Z despite ASCII 'Z' > '.'
        assertFalse(CarHubCloudSyncClient.shouldKeepLocal("2026-12-16T10:00:00Z", "2026-12-16T10:00:00.999Z"))
        assertTrue(CarHubCloudSyncClient.shouldKeepLocal("2026-12-16T10:00:01Z", "2026-12-16T10:00:00.999Z"))

        // 2. Concurrent Head Unit vs BT Stereo -> Head Unit wins by default
        val huTrip = TripLogEntity(
            id = "trip_hu_1",
            vehicleId = "veh_1",
            year = 2026,
            startTime = "2026-12-16T08:00:00Z",
            endTime = "2026-12-16T08:30:00Z",
            rawGpsKm = 15.2,
            obdDistanceKm = 0.0,
            adjustedOdoKm = 15.2,
            scaleFactor = 1.0,
            checkpointStart = 1000.0,
            checkpointEnd = 1015.2,
            triggerSource = TriggerSource.HEAD_UNIT,
            isReconciled = false,
            updatedAt = "2026-12-16T08:30:05Z",
        )
        val btTrip = huTrip.copy(
            id = "trip_bt_1",
            triggerSource = TriggerSource.BT_STEREO,
            rawGpsKm = 15.0,
        )
        val (kept1, dropped1) = CarHubCloudSyncClient.deduplicateOverlappingTrips(listOf(btTrip, huTrip))
        assertEquals(listOf("trip_hu_1"), kept1.map { it.id })
        assertEquals(listOf("trip_bt_1"), dropped1)

        // 3. Reconciled/manually edited BT trip beats unedited Head Unit trip
        val editedBtTrip = btTrip.copy(
            isReconciled = true,
            updatedAt = "2026-12-16T09:00:00Z",
        )
        val (kept2, dropped2) = CarHubCloudSyncClient.deduplicateOverlappingTrips(listOf(huTrip, editedBtTrip))
        assertEquals(listOf("trip_bt_1"), kept2.map { it.id })
        assertEquals(listOf("trip_hu_1"), dropped2)
    }

    @Test
    fun `CloudSync consolidateParkingLogs merges phone pillar photo with head unit spot and enforces 1 active`() {
        val olderSpot = ParkingLogEntity(
            id = "park_old",
            vehicleId = "veh_1",
            year = 2026,
            lat = 13.7000,
            lng = 100.5000,
            floorZonePillar = "B1",
            triggerSource = TriggerSource.HEAD_UNIT,
            isActive = true,
            savedAt = "2026-12-15T10:00:00Z",
            updatedAt = "2026-12-15T10:00:00Z",
        )
        val headUnitNow = ParkingLogEntity(
            id = "park_hu_now",
            vehicleId = "veh_1",
            year = 2026,
            lat = 13.75630,
            lng = 100.50180,
            floorZonePillar = "จุดจอด GPS",
            triggerSource = TriggerSource.HEAD_UNIT,
            isActive = true,
            savedAt = "2026-12-16T12:00:00Z",
            updatedAt = "2026-12-16T12:00:00Z",
        )
        val phoneNow = ParkingLogEntity(
            id = "park_phone_now",
            vehicleId = "veh_1",
            year = 2026,
            lat = 13.75635,
            lng = 100.50182,
            floorZonePillar = "3F เสา C12",
            localPhotoPath = "content://media/photo_pillar.jpg",
            timerMinutes = 120,
            triggerSource = TriggerSource.BT_STEREO,
            isActive = true,
            savedAt = "2026-12-16T12:00:30Z",
            updatedAt = "2026-12-16T12:01:00Z",
        )

        val (kept, dropped) = CarHubCloudSyncClient.consolidateParkingLogs(listOf(olderSpot, headUnitNow, phoneNow))
        assertEquals(2, kept.size)
        assertEquals(listOf("park_hu_now"), dropped)
        val activeSpots = kept.filter { it.isActive }
        assertEquals(1, activeSpots.size)
        assertEquals("3F เสา C12", activeSpots.first().floorZonePillar)
        assertEquals("content://media/photo_pillar.jpg", activeSpots.first().localPhotoPath)
        assertEquals(120, activeSpots.first().timerMinutes)
        assertFalse(kept.first { it.id == "park_old" }.isActive)
    }

    @Test
    fun `YouTube and YT Music package lists are disjoint and do not fall back to generic music app`() {
        assertTrue(YT_MUSIC_PACKAGES.intersect(YOUTUBE_PACKAGES.toSet()).isEmpty())
        assertTrue(YT_MUSIC_PACKAGES.intersect(SPOTIFY_PACKAGES.toSet()).isEmpty())
        assertTrue(YOUTUBE_PACKAGES.intersect(SPOTIFY_PACKAGES.toSet()).isEmpty())

        assertTrue("com.google.android.apps.youtube.music" in YT_MUSIC_PACKAGES)
        assertTrue("com.google.android.youtube" in YOUTUBE_PACKAGES)

        // When none of the target packages are installed, resolver must return null
        // (so caller opens the target app web URL instead of hijacking to default music player).
        assertNull(resolveFirstLaunchIntentForPackages(context.packageManager, YOUTUBE_PACKAGES))
    }

    @Test
    fun `browser resolver prioritizes Brave over fallback browsers and falls back to Chrome`() {
        assertEquals("com.brave.browser", BRAVE_BROWSER_PACKAGES.first())
        assertTrue("com.android.chrome" in FALLBACK_BROWSER_PACKAGES)

        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val chromePkg = "com.android.chrome"
        val bravePkg = "com.brave.browser"

        val chromeResolve = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = chromePkg
                name = "$chromePkg.Main"
            }
        }
        val braveResolve = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = bravePkg
                name = "$bravePkg.Main"
            }
        }

        // Only Chrome installed -> falls back to Chrome
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(chromePkg),
            chromeResolve,
        )
        assertEquals(chromePkg, resolvePreferredBrowserPackage(context.packageManager))
        assertEquals(chromePkg, buildPreferredBrowserUrlIntent(context.packageManager, "https://example.com").`package`)

        // Both Chrome and Brave installed -> prefers Brave
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(bravePkg),
            braveResolve,
        )
        assertEquals(bravePkg, resolvePreferredBrowserPackage(context.packageManager))
        assertEquals(bravePkg, buildPreferredBrowserUrlIntent(context.packageManager, "https://example.com").`package`)
    }
}
