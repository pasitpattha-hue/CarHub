package com.carhub.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.VehicleEntity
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
}
