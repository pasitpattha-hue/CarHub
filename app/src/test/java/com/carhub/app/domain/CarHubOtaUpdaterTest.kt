package com.carhub.app.domain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.remote.CarHubOtaUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CarHubOtaUpdaterTest {

    @Test
    fun `normalizeVersionTag strips leading v and whitespace`() {
        assertEquals("1.0.1", CarHubOtaUpdater.normalizeVersionTag("v1.0.1"))
        assertEquals("1.2.3-beta.1", CarHubOtaUpdater.normalizeVersionTag(" V1.2.3-beta.1 "))
        assertEquals("2.0.0", CarHubOtaUpdater.normalizeVersionTag("2.0.0"))
    }

    @Test
    fun `isNewerVersion compares semantic versions and pre-releases accurately`() {
        assertTrue(CarHubOtaUpdater.isNewerVersion("1.0.1", "1.0.0"))
        assertTrue(CarHubOtaUpdater.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(CarHubOtaUpdater.isNewerVersion("v2.0.0", "1.9.9"))
        assertFalse(CarHubOtaUpdater.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(CarHubOtaUpdater.isNewerVersion("1.0.0", "1.0.1"))

        // Pre-release precedence: 1.0.1 > 1.0.1-rc.2 > 1.0.1-rc.1 > 1.0.0
        assertTrue(CarHubOtaUpdater.isNewerVersion("1.0.1-rc.1", "1.0.0"))
        assertTrue(CarHubOtaUpdater.isNewerVersion("1.0.1-rc.2", "1.0.1-rc.1"))
        assertTrue(CarHubOtaUpdater.isNewerVersion("1.0.1", "1.0.1-rc.2"))
        assertFalse(CarHubOtaUpdater.isNewerVersion("1.0.0-beta.1", "1.0.0"))
    }

    @Test
    fun `parseReleaseJson extracts tag, changelog, and first APK asset`() {
        val sampleJson = """
            {
              "tag_name": "v1.0.2",
              "html_url": "https://github.com/pasitpattha-hue/CarHub/releases/tag/v1.0.2",
              "body": "- Added RHD 2000x1200 Cockpit\n- Added OTA updater",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://example.com/checksums.txt"
                },
                {
                  "name": "CarHub-v1.0.2-android.apk",
                  "size": 14123456,
                  "browser_download_url": "https://github.com/pasitpattha-hue/CarHub/releases/download/v1.0.2/CarHub-v1.0.2-android.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = CarHubOtaUpdater.parseReleaseJson(sampleJson, currentVersion = "1.0.0")
        assertEquals("v1.0.2", parsed.tagName)
        assertEquals("1.0.2", parsed.versionName)
        assertEquals("1.0.0", parsed.currentVersionName)
        assertTrue(parsed.isUpdateAvailable)
        assertEquals("CarHub-v1.0.2-android.apk", parsed.apkFileName)
        assertEquals(14123456L, parsed.apkSizeBytes)
        assertTrue(parsed.apkDownloadUrl!!.endsWith("CarHub-v1.0.2-android.apk"))
        assertTrue(parsed.changelog.contains("RHD 2000x1200"))
    }

    @Test
    fun `parseReleaseTagFromRedirectUrl and buildDeterministicApkDownloadUrl handle rate-limit redirect fallback`() {
        assertEquals(
            "v1.3.8",
            CarHubOtaUpdater.parseReleaseTagFromRedirectUrl("https://github.com/pasitpattha-hue/CarHub/releases/tag/v1.3.8"),
        )
        assertEquals(
            "v2.0.0-rc.1",
            CarHubOtaUpdater.parseReleaseTagFromRedirectUrl("https://github.com/pasitpattha-hue/CarHub/releases/tag/v2.0.0-rc.1?source=latest"),
        )
        assertEquals(null, CarHubOtaUpdater.parseReleaseTagFromRedirectUrl("https://github.com/pasitpattha-hue/CarHub/releases"))
        assertEquals(
            "https://github.com/pasitpattha-hue/CarHub/releases/download/v1.3.8/CarHub-v1.3.8-android.apk",
            CarHubOtaUpdater.buildDeterministicApkDownloadUrl("1.3.8"),
        )
        assertEquals(
            "https://github.com/pasitpattha-hue/CarHub/releases/download/v1.3.8/CarHub-v1.3.8-android.apk",
            CarHubOtaUpdater.buildDeterministicApkDownloadUrl("v1.3.8"),
        )
    }
}
