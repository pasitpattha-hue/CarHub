package com.carhub.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.data.remote.CarHubDriveAppConfig
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.CarHubGoogleDriveClient
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.PendingManualVehicleOdo
import kotlinx.coroutines.test.runTest
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CarHubGoogleDriveClientTest {

    @Test
    fun `serializeDriveConfigJson and parseDriveConfigJson roundtrip cleanly`() {
        val original = CarHubDriveAppConfig(
            schemaVersion = 1,
            spreadsheetId = "sheet_abc_1234567890",
            gasUrl = "https://script.google.com/macros/s/AKfycbTest123/exec",
            activeYear = 2026,
            autoCloudSync = true,
            updatedAt = "2026-12-13T13:00:00Z",
            updatedBy = "android",
        )
        val json = CarHubGoogleDriveClient.serializeDriveConfigJson(original)
        val parsed = CarHubGoogleDriveClient.parseDriveConfigJson(json)
        assertEquals(original, parsed)
        assertNull(CarHubGoogleDriveClient.parseDriveConfigJson("not json"))
        assertNull(CarHubGoogleDriveClient.parseDriveConfigJson("   "))
    }

    @Test
    fun `buildWorkbookSearchQuery targets exact year CarHub spreadsheet`() {
        val q = CarHubGoogleDriveClient.buildWorkbookSearchQuery(2026)
        assertTrue(q.contains("name = '2026_CarHub'"))
        assertTrue(q.contains("application/vnd.google-apps.spreadsheet"))
        assertTrue(q.contains("trashed = false"))
    }

    @Test
    fun `parseBatchGetResponse handles quoted and unquoted ranges and empty values`() {
        val raw = """
            {
              "spreadsheetId": "sheet_1",
              "valueRanges": [
                {
                  "range": "'VEHICLES'!A1:U2",
                  "values": [
                    ["vehicleId", "name"],
                    ["veh_1", "Primary Car"]
                  ]
                },
                {
                  "range": "FUEL_LOGS!A1:Z100"
                }
              ]
            }
        """.trimIndent()
        val tabs = CarHubGoogleDriveClient.parseBatchGetResponse(raw)
        assertEquals(2, tabs.size)
        assertEquals(listOf("veh_1", "Primary Car"), tabs["VEHICLES"]?.get(1))
        assertEquals(emptyList<List<String>>(), tabs["FUEL_LOGS"])
    }

    @Test
    fun `CarHubAutomationPrefs persists and clears Google Auth profile and token`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CarHubAutomationPrefs.saveGoogleAuth(
            context = context,
            email = "driver@example.com",
            name = "Driver Demo",
            accessToken = "ya29.dummy-token",
            expiresAtEpochMs = 1_900_000_000_000L,
        )
        assertTrue(CarHubAutomationPrefs.isGoogleSignedIn(context))
        assertEquals("driver@example.com", CarHubAutomationPrefs.getGoogleAccountEmail(context))
        assertEquals("Driver Demo", CarHubAutomationPrefs.getGoogleAccountName(context))
        assertEquals("ya29.dummy-token", CarHubAutomationPrefs.getGoogleAccessToken(context))
        assertEquals(1_900_000_000_000L, CarHubAutomationPrefs.getGoogleTokenExpiresAt(context))

        CarHubAutomationPrefs.clearGoogleAuth(context)
        assertFalse(CarHubAutomationPrefs.isGoogleSignedIn(context))
        assertEquals("", CarHubAutomationPrefs.getGoogleAccountEmail(context))
        assertEquals("", CarHubAutomationPrefs.getGoogleAccountName(context))
        assertEquals("", CarHubAutomationPrefs.getGoogleAccessToken(context))
        assertEquals(0L, CarHubAutomationPrefs.getGoogleTokenExpiresAt(context))
    }

    @Test
    fun `Drive app config round-trips Desktop keys and preserves remote fields on Android merge`() {
        val existing = CarHubDriveAppConfig(
            schemaVersion = 1,
            spreadsheetId = "sheet_old",
            gasUrl = "https://script.google.com/macros/s/old/exec",
            activeYear = 2026,
            autoCloudSync = true,
            updatedAt = "2026-12-16T08:00:00Z",
            updatedBy = "desktop",
            geminiApiKey = "AIzaTestKey123",
            googleClientId = "123456-abc.apps.googleusercontent.com",
            githubReadToken = "github_pat_test",
        )
        val json = CarHubGoogleDriveClient.serializeDriveConfigJson(existing)
        val parsed = CarHubGoogleDriveClient.parseDriveConfigJson(json)
        assertNotNull(parsed)
        assertEquals("AIzaTestKey123", parsed?.geminiApiKey)
        assertEquals("123456-abc.apps.googleusercontent.com", parsed?.googleClientId)
        assertEquals("github_pat_test", parsed?.githubReadToken)

        val androidIncoming = CarHubDriveAppConfig(
            schemaVersion = 1,
            spreadsheetId = "sheet_new",
            gasUrl = "",
            activeYear = 2026,
            autoCloudSync = true,
            updatedAt = "2026-12-17T01:00:00Z",
            updatedBy = "android",
        )
        val merged = CarHubGoogleDriveClient.mergePreservingRemoteFields(parsed, androidIncoming)
        assertEquals("sheet_new", merged.spreadsheetId)
        assertEquals("https://script.google.com/macros/s/old/exec", merged.gasUrl)
        assertEquals("AIzaTestKey123", merged.geminiApiKey)
        assertEquals("123456-abc.apps.googleusercontent.com", merged.googleClientId)
        assertEquals("github_pat_test", merged.githubReadToken)
        assertEquals("android", merged.updatedBy)
    }

    @Test
    fun `restoreDriveConfigLocally restores Gemini API key when blank without overwriting local override`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CarHubGeminiService.setRuntimeApiKey(context, "")
        CarHubAutomationPrefs.setSpreadsheetId(context, "")
        CarHubAutomationPrefs.setGasUrl(context, "")

        val remoteCfg = CarHubDriveAppConfig(
            schemaVersion = 1,
            spreadsheetId = "1RestoredSheetABC",
            gasUrl = "https://script.google.com/macros/s/AKfycbTestRestore/exec",
            activeYear = 2026,
            autoCloudSync = true,
            updatedAt = "2026-12-17T01:10:00Z",
            updatedBy = "desktop",
            geminiApiKey = "AIzaRestoredFromDriveKey",
        )

        val (sheet, gas) = CarHubCloudSyncClient.restoreDriveConfigLocally(context, remoteCfg)
        assertEquals("1RestoredSheetABC", sheet)
        assertEquals("https://script.google.com/macros/s/AKfycbTestRestore/exec", gas)
        assertEquals("AIzaRestoredFromDriveKey", CarHubGeminiService.getConfiguredApiKey(context))

        // Local override must NOT be overwritten by a different remote key
        CarHubGeminiService.setRuntimeApiKey(context, "AIzaLocalOverrideKey")
        CarHubCloudSyncClient.restoreDriveConfigLocally(
            context,
            remoteCfg.copy(geminiApiKey = "AIzaDifferentRemoteKey"),
        )
        assertEquals("AIzaLocalOverrideKey", CarHubGeminiService.getConfiguredApiKey(context))
        CarHubGeminiService.setRuntimeApiKey(context, "")
    }

    @Test
    fun `pending manual ODO protects Head Unit edit against stale Phone push, allows newer distinct edit, and syncs Desktop lastConfirmedOdoKm`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CarHubDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.carHubDao()
            val vId = "veh_sync_guard"
            CarHubAutomationPrefs.clearPendingManualOdo(context, vId)

            val editMs = 1_800_000_000_000L
            val editIso = Instant.ofEpochMilli(editMs).toString()
            val stalePhoneRemoteIso = Instant.ofEpochMilli(editMs + 30_000L).toString()
            val newerManualRemoteIso = Instant.ofEpochMilli(editMs + 60_000L).toString()

            dao.upsertVehicle(
                VehicleEntity(
                    id = vId,
                    year = 2026,
                    name = "Head Unit Sedan",
                    plateNumber = "9กข 1234",
                    makeModel = "Demo Sedan",
                    fuelMode = VehicleFuelMode.GASOLINE,
                    initialOdoKm = 240000.0,
                    currentOdoKm = 240150.0,
                    lastConfirmedOdoKm = 240150.0,
                    tankCapacityLiters = 45.0,
                    updatedAt = editIso,
                )
            )
            CarHubAutomationPrefs.savePendingManualOdo(
                context,
                PendingManualVehicleOdo(
                    vehicleId = vId,
                    year = 2026,
                    previousConfirmedOdoKm = 240042.0,
                    initialOdoKm = 240000.0,
                    currentOdoKm = 240150.0,
                    lastConfirmedOdoKm = 240150.0,
                    editedAtIso = editIso,
                    editedAtEpochMs = editMs,
                ),
            )

            // 1. Stale Phone BT-disconnect push (lastConfirmedOdoKm=240042, currentOdoKm=240054, +30s newer timestamp)
            // Must NOT overwrite Head Unit's pending manual ODO (240150)!
            val headers = listOf(
                "vehicleId", "name", "makeModel", "year", "plateNumber", "powertrain",
                "tankCapacityLiters", "batteryCapacityKwh", "gaugeTotalTicks", "currentOdoKm",
                "calibrationFactor", "frontPsiTarget", "rearPsiTarget", "btDeviceName",
                "obdDeviceAddress", "obdProtocol", "suggestedWalletId", "lastConfirmedOdoKm",
                "btStereoMac", "isPrimary", "updatedAt", "initialOdoKm"
            )
            CarHubCloudSyncClient.mergeRemoteTabsIntoRoom(
                context = context,
                dao = dao,
                year = 2026,
                tabs = mapOf(
                    "VEHICLES" to listOf(
                        headers,
                        listOf(
                            vId, "Head Unit Sedan", "Demo Sedan", "2026", "9กข 1234", "gasoline",
                            "45.00", "", "10", "240054.00",
                            "1.0", "33", "32", "", "", "MOCK", "wallet_car_main", "240042.00",
                            "", "TRUE", stalePhoneRemoteIso, "240000.00",
                        ),
                    )
                ),
            )
            val afterStalePull = dao.getVehicleById(vId)!!
            assertEquals(240150.0, afterStalePull.currentOdoKm, 0.01)
            assertEquals(240150.0, afterStalePull.lastConfirmedOdoKm, 0.01)
            assertTrue(
                CarHubCloudSyncClient.parseUpdatedAtEpochMs(afterStalePull.updatedAt) >
                    CarHubCloudSyncClient.parseUpdatedAtEpochMs(stalePhoneRemoteIso)
            )
            assertTrue(CarHubAutomationPrefs.getPendingManualOdos(context).containsKey(vId))

            // 2. Genuine newer distinct manual ODO edit from Phone (+60s, lastConfirmedOdoKm=240300) wins and clears pending
            CarHubCloudSyncClient.mergeRemoteTabsIntoRoom(
                context = context,
                dao = dao,
                year = 2026,
                tabs = mapOf(
                    "VEHICLES" to listOf(
                        headers,
                        listOf(
                            vId, "Head Unit Sedan", "Demo Sedan", "2026", "9กข 1234", "gasoline",
                            "45.00", "", "10", "240300.00",
                            "1.0", "33", "32", "", "", "MOCK", "wallet_car_main", "240300.00",
                            "", "TRUE", newerManualRemoteIso, "240000.00",
                        ),
                    )
                ),
            )
            val afterNewerManual = dao.getVehicleById(vId)!!
            assertEquals(240300.0, afterNewerManual.currentOdoKm, 0.01)
            assertEquals(240300.0, afterNewerManual.lastConfirmedOdoKm, 0.01)
            assertFalse(CarHubAutomationPrefs.getPendingManualOdos(context).containsKey(vId))

            // 3. Desktop push omitting lastConfirmedOdoKm must update Android lastConfirmedOdoKm to currentOdoKm
            val desktopRemoteIso = Instant.ofEpochMilli(editMs + 120_000L).toString()
            CarHubCloudSyncClient.mergeRemoteTabsIntoRoom(
                context = context,
                dao = dao,
                year = 2026,
                tabs = mapOf(
                    "VEHICLES" to listOf(
                        headers,
                        listOf(
                            vId, "Head Unit Sedan", "Demo Sedan", "2026", "9กข 1234", "gasoline",
                            "45.00", "", "10", "240450.00",
                            "1.0", "33", "32", "", "", "MOCK", "wallet_car_main", "",
                            "", "TRUE", desktopRemoteIso, "240000.00",
                        ),
                    )
                ),
            )
            val afterDesktop = dao.getVehicleById(vId)!!
            assertEquals(240450.0, afterDesktop.currentOdoKm, 0.01)
            assertEquals(240450.0, afterDesktop.lastConfirmedOdoKm, 0.01)
        } finally {
            CarHubAutomationPrefs.clearPendingManualOdo(context, "veh_sync_guard")
            db.close()
        }
    }

    @Test
    fun `empty or partial maintenance tabs never wipe saved user maintenance records even when in lastSyncedIds`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CarHubDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.carHubDao()
            val vId = "veh_maint_safe"
            dao.upsertVehicle(
                VehicleEntity(
                    id = vId,
                    year = 2026,
                    name = "Test Car",
                    plateNumber = "กข 1111",
                    makeModel = "Demo Sedan",
                    fuelMode = VehicleFuelMode.GASOLINE,
                    initialOdoKm = 50000.0,
                    currentOdoKm = 50000.0,
                    lastConfirmedOdoKm = 50000.0,
                    tankCapacityLiters = 45.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )
            dao.upsertSchedule(
                MaintenanceScheduleEntity(
                    id = "sched_user_coolant",
                    vehicleId = vId,
                    year = 2026,
                    category = MaintenanceCategory.PM_SCHEDULED,
                    itemKey = "coolant_custom",
                    title = "Engine Coolant",
                    titleTh = "น้ำยาหล่อเย็น",
                    intervalKm = 40000.0,
                    intervalDays = 720,
                    lastDoneOdoKm = 50000.0,
                    lastDoneDate = "2026-12-01",
                    baselineCost = 900.0,
                    isActive = true,
                    notes = "OEM Premix",
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )
            dao.upsertMaintenanceLog(
                MaintenanceLogEntity(
                    id = "maint_user_coolant_1",
                    vehicleId = vId,
                    scheduleId = "sched_user_coolant",
                    year = 2026,
                    category = MaintenanceCategory.PM_SCHEDULED,
                    itemKey = "coolant_custom",
                    title = "เปลี่ยนน้ำยาหล่อเย็น",
                    date = "2026-12-01",
                    odometerKm = 50000.0,
                    partsCost = 600.0,
                    laborCost = 300.0,
                    totalCost = 900.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )
            CarHubAutomationPrefs.setLastSyncedEntityIds(
                context,
                setOf("sched_user_coolant", "maint_user_coolant_1"),
            )

            // Simulate blank-sheet / partial pull where MAINTENANCE tabs are empty (no rows / header only)
            CarHubCloudSyncClient.mergeRemoteTabsIntoRoom(
                context = context,
                dao = dao,
                year = 2026,
                tabs = mapOf(
                    "MAINTENANCE_SCHEDULES" to emptyList(),
                    "MAINTENANCE_LOGS" to listOf(listOf("maintLogId", "vehicleId", "title")),
                ),
            )

            assertEquals(listOf("sched_user_coolant"), dao.getSchedulesByYear(2026).map { it.id })
            assertEquals(listOf("maint_user_coolant_1"), dao.getMaintenanceLogsByYear(2026).map { it.id })
        } finally {
            CarHubAutomationPrefs.setLastSyncedEntityIds(context, emptySet())
            db.close()
        }
    }

    @Test
    fun `explicit TOMBSTONE rows delete targets across devices, legacy presets prune on valid header, and notes round-trip`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CarHubDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.carHubDao()
            val vId = "veh_tomb_test"
            dao.upsertVehicle(
                VehicleEntity(
                    id = vId,
                    year = 2026,
                    name = "Test Car",
                    plateNumber = "ขค 2222",
                    makeModel = "Demo Sedan",
                    fuelMode = VehicleFuelMode.GASOLINE,
                    initialOdoKm = 10000.0,
                    currentOdoKm = 10000.0,
                    lastConfirmedOdoKm = 10000.0,
                    tankCapacityLiters = 45.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )
            dao.upsertSchedules(
                listOf(
                    MaintenanceScheduleEntity(
                        id = "sched_keep_notes",
                        vehicleId = vId,
                        year = 2026,
                        category = MaintenanceCategory.PM_SCHEDULED,
                        itemKey = "custom_belt",
                        title = "Drive Belt",
                        titleTh = "สายพานหน้าเครื่อง",
                        intervalKm = 60000.0,
                        intervalDays = 1080,
                        lastDoneOdoKm = 10000.0,
                        lastDoneDate = "2026-12-01",
                        baselineCost = 1500.0,
                        notes = "Check tension",
                        updatedAt = "2026-12-20T10:00:00Z",
                    ),
                    MaintenanceScheduleEntity(
                        id = "sched_delete_me",
                        vehicleId = vId,
                        year = 2026,
                        category = MaintenanceCategory.PARTS_REPAIR,
                        itemKey = "custom_old",
                        title = "Old Schedule",
                        titleTh = "Old Schedule",
                        intervalKm = 10000.0,
                        intervalDays = null,
                        lastDoneOdoKm = 10000.0,
                        lastDoneDate = "2026-12-01",
                        baselineCost = 500.0,
                        updatedAt = "2026-12-20T10:00:00Z",
                    ),
                    MaintenanceScheduleEntity(
                        id = "${vId}_engine_oil",
                        vehicleId = vId,
                        year = 2026,
                        category = MaintenanceCategory.PM_SCHEDULED,
                        itemKey = "engine_oil",
                        title = "Legacy Preset",
                        titleTh = "Legacy Preset",
                        intervalKm = 10000.0,
                        intervalDays = 180,
                        lastDoneOdoKm = 10000.0,
                        lastDoneDate = "2026-12-01",
                        baselineCost = 1000.0,
                        updatedAt = "2026-12-20T10:00:00Z",
                    ),
                )
            )
            dao.upsertMaintenanceLog(
                MaintenanceLogEntity(
                    id = "maint_delete_me",
                    vehicleId = vId,
                    scheduleId = "sched_delete_me",
                    year = 2026,
                    category = MaintenanceCategory.PARTS_REPAIR,
                    itemKey = "custom_old",
                    title = "Deleted Log",
                    date = "2026-12-01",
                    odometerKm = 10000.0,
                    partsCost = 500.0,
                    laborCost = 0.0,
                    totalCost = 500.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )

            // Build tabs with explicit tombstones (verifies notes header + TOMBSTONE rows)
            val exported = CarHubCloudSyncClient.buildTwelveTabRows(
                dao = dao,
                year = 2026,
                deletedIds = listOf("sched_delete_me", "maint_delete_me"),
            )
            assertTrue(exported["MAINTENANCE_SCHEDULES"]!![0].contains("notes"))
            assertTrue(
                exported["ANALYTICS_HUB_OUTBOX"]!!.drop(1).any {
                    it[0] == "TOMBSTONE" && it[13] == "sched_delete_me"
                }
            )

            // Merge on a second view where legacy preset is absent from valid header & tombstones arrive
            CarHubCloudSyncClient.mergeRemoteTabsIntoRoom(
                context = context,
                dao = dao,
                year = 2026,
                tabs = mapOf(
                    "MAINTENANCE_SCHEDULES" to listOf(exported["MAINTENANCE_SCHEDULES"]!![0]),
                    "ANALYTICS_HUB_OUTBOX" to exported["ANALYTICS_HUB_OUTBOX"]!!,
                ),
            )
            val remainingScheds = dao.getSchedulesByYear(2026)
            assertEquals(listOf("sched_keep_notes"), remainingScheds.map { it.id })
            assertEquals("Check tension", remainingScheds.first().notes)
            assertTrue(dao.getMaintenanceLogsByYear(2026).isEmpty())
            assertTrue(CarHubAutomationPrefs.getDeletedEntityIds(context).contains("sched_delete_me"))
            assertTrue(CarHubAutomationPrefs.getDeletedEntityIds(context).contains("maint_delete_me"))
        } finally {
            CarHubAutomationPrefs.removeDeletedEntityId(context, "sched_delete_me")
            CarHubAutomationPrefs.removeDeletedEntityId(context, "maint_delete_me")
            db.close()
        }
    }

    @Test
    fun `clearDemoDataIfRemoteHasRealVehicles rescues user maintenance records linked to demo vehicle`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CarHubDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.carHubDao()
            com.carhub.app.data.local.SeedFixtures.seedIfEmpty(dao)
            dao.upsertSchedule(
                MaintenanceScheduleEntity(
                    id = "sched_user_on_demo",
                    vehicleId = com.carhub.app.data.local.SeedFixtures.DEMO_VEHICLE_ID,
                    year = 2026,
                    category = MaintenanceCategory.PM_SCHEDULED,
                    itemKey = "user_coolant",
                    title = "User Coolant",
                    titleTh = "User Coolant",
                    intervalKm = 40000.0,
                    intervalDays = 720,
                    lastDoneOdoKm = 24000.0,
                    lastDoneDate = "2026-12-01",
                    baselineCost = 800.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )
            dao.upsertMaintenanceLog(
                MaintenanceLogEntity(
                    id = "maint_user_on_demo",
                    vehicleId = com.carhub.app.data.local.SeedFixtures.DEMO_VEHICLE_ID,
                    scheduleId = "sched_user_on_demo",
                    year = 2026,
                    category = MaintenanceCategory.PM_SCHEDULED,
                    itemKey = "user_coolant",
                    title = "User Coolant Change",
                    date = "2026-12-01",
                    odometerKm = 24000.0,
                    partsCost = 500.0,
                    laborCost = 300.0,
                    totalCost = 800.0,
                    updatedAt = "2026-12-20T10:00:00Z",
                )
            )

            val headers = listOf("vehicleId", "name", "year")
            CarHubCloudSyncClient.clearDemoDataIfRemoteHasRealVehicles(
                context = context,
                dao = dao,
                year = 2026,
                remoteTabs = mapOf(
                    "VEHICLES" to listOf(headers, listOf("veh_real_01", "Real Car", "2026")),
                ),
            )

            assertFalse(dao.getVehiclesByYear(2026).any { it.id == com.carhub.app.data.local.SeedFixtures.DEMO_VEHICLE_ID })
            val rescuedSched = dao.getSchedulesByYear(2026).firstOrNull { it.id == "sched_user_on_demo" }
            val rescuedLog = dao.getMaintenanceLogsByYear(2026).firstOrNull { it.id == "maint_user_on_demo" }
            assertNotNull(rescuedSched)
            assertNotNull(rescuedLog)
            assertEquals("veh_real_01", rescuedSched?.vehicleId)
            assertEquals("veh_real_01", rescuedLog?.vehicleId)
        } finally {
            db.close()
        }
    }
}
