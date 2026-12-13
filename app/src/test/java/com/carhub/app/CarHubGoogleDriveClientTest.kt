package com.carhub.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.remote.CarHubDriveAppConfig
import com.carhub.app.data.remote.CarHubGoogleDriveClient
import com.carhub.app.service.CarHubAutomationPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
