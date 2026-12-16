package com.carhub.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.data.remote.CarHubDriveAppConfig
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.CarHubGoogleDriveClient
import com.carhub.app.service.CarHubAutomationPrefs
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
}
