package com.carhub.app.data.remote

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class CarHubDriveAppConfig(
    val schemaVersion: Int = 1,
    val spreadsheetId: String = "",
    val gasUrl: String = "",
    val activeYear: Int = 2026,
    val autoCloudSync: Boolean = true,
    val updatedAt: String = "",
    val updatedBy: String = "android",
    val geminiApiKey: String = "",
    val googleClientId: String = "",
    val githubReadToken: String = "",
)

class GoogleAuthExpiredException(message: String) : IllegalStateException(message)

/**
 * Direct Google Drive (appDataFolder + Drive search) & Google Sheets API v4 client.
 * Allows seamless cross-device restore after Sign in with Gmail without requiring an Apps Script URL.
 */
object CarHubGoogleDriveClient {

    const val CONFIG_FILE_NAME = "carhub-config.json"
    const val DRIVE_FOLDER_NAME = "CarHub"

    val TWELVE_TAB_ORDER = listOf(
        "VEHICLES",
        "FUEL_LOGS",
        "TRIP_LOGS",
        "OBD_TELEMETRY",
        "DTC_LOGS",
        "MAINTENANCE_SCHEDULES",
        "MAINTENANCE_LOGS",
        "PARKING_LOGS",
        "TOLLS_OTHER",
        "EMERGENCY_DOCS",
        "GEOFENCES",
        "ANALYTICS_HUB_OUTBOX",
    )

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    internal fun serializeDriveConfigJson(config: CarHubDriveAppConfig): String =
        JSONObject().apply {
            put("schemaVersion", config.schemaVersion)
            put("spreadsheetId", config.spreadsheetId)
            put("gasUrl", config.gasUrl)
            put("activeYear", config.activeYear)
            put("autoCloudSync", config.autoCloudSync)
            put("updatedAt", config.updatedAt)
            put("updatedBy", config.updatedBy)
            if (config.geminiApiKey.isNotBlank()) put("geminiApiKey", config.geminiApiKey)
            if (config.googleClientId.isNotBlank()) put("googleClientId", config.googleClientId)
            if (config.githubReadToken.isNotBlank()) put("githubReadToken", config.githubReadToken)
        }.toString(2)

    internal fun parseDriveConfigJson(rawJson: String): CarHubDriveAppConfig? {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            CarHubDriveAppConfig(
                schemaVersion = obj.optInt("schemaVersion", 1),
                spreadsheetId = obj.optString("spreadsheetId", "").trim(),
                gasUrl = obj.optString("gasUrl", "").trim(),
                activeYear = obj.optInt("activeYear", 2026),
                autoCloudSync = obj.optBoolean("autoCloudSync", true),
                updatedAt = obj.optString("updatedAt", "").trim(),
                updatedBy = obj.optString("updatedBy", "").trim(),
                geminiApiKey = obj.optString("geminiApiKey", "").trim(),
                googleClientId = obj.optString("googleClientId", "").trim(),
                githubReadToken = obj.optString("githubReadToken", "").trim(),
            )
        }.getOrNull()
    }

    internal fun mergePreservingRemoteFields(
        existing: CarHubDriveAppConfig?,
        incoming: CarHubDriveAppConfig,
    ): CarHubDriveAppConfig = incoming.copy(
        spreadsheetId = incoming.spreadsheetId.ifBlank { existing?.spreadsheetId.orEmpty() },
        gasUrl = incoming.gasUrl.ifBlank { existing?.gasUrl.orEmpty() },
        geminiApiKey = incoming.geminiApiKey.ifBlank { existing?.geminiApiKey.orEmpty() },
        googleClientId = incoming.googleClientId.ifBlank { existing?.googleClientId.orEmpty() },
        githubReadToken = incoming.githubReadToken.ifBlank { existing?.githubReadToken.orEmpty() },
    )

    internal fun buildWorkbookSearchQuery(year: Int): String =
        "name = '${year}_CarHub' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false"

    internal fun parseBatchGetResponse(rawJson: String): Map<String, List<List<String>>> {
        val out = LinkedHashMap<String, List<List<String>>>()
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return out
        val valueRanges = obj.optJSONArray("valueRanges") ?: return out
        for (i in 0 until valueRanges.length()) {
            val vr = valueRanges.optJSONObject(i) ?: continue
            val rawRange = vr.optString("range", "")
            val titlePart = rawRange.substringBefore('!').trim().removeSurrounding("'")
            if (titlePart.isBlank()) continue
            val valuesArr = vr.optJSONArray("values")
            if (valuesArr == null) {
                out[titlePart] = emptyList()
                continue
            }
            val rows = ArrayList<List<String>>(valuesArr.length())
            for (r in 0 until valuesArr.length()) {
                val rowArr = valuesArr.optJSONArray(r) ?: continue
                val row = ArrayList<String>(rowArr.length())
                for (c in 0 until rowArr.length()) {
                    val cell = rowArr.opt(c)
                    row.add(if (cell == null || cell == JSONObject.NULL) "" else cell.toString())
                }
                rows.add(row)
            }
            out[titlePart] = rows
        }
        return out
    }

    private fun checkAuthOrThrow(code: Int, contextLabel: String) {
        if (code == 401) {
            throw GoogleAuthExpiredException("สิทธิ์เข้าถึง Google หมดอายุ ($contextLabel) กรุณาเข้าสู่ระบบ Gmail ใหม่อีกครั้ง")
        }
    }

    suspend fun readAppDataConfig(accessToken: String): Pair<String, CarHubDriveAppConfig>? {
        val q = URLEncoder.encode("name = '$CONFIG_FILE_NAME' and trashed = false", "UTF-8")
        val listUrl = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$q&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id,name,modifiedTime)"
        val listReq = Request.Builder()
            .url(listUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        val fileId = httpClient.newCall(listReq).execute().use { res ->
            checkAuthOrThrow(res.code, "appDataFolder list")
            if (!res.isSuccessful) return null
            val files = JSONObject(res.body?.string().orEmpty()).optJSONArray("files") ?: return null
            files.optJSONObject(0)?.optString("id", "").orEmpty()
        }
        if (fileId.isBlank()) return null

        val mediaUrl = "https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        val mediaReq = Request.Builder()
            .url(mediaUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return httpClient.newCall(mediaReq).execute().use { res ->
            checkAuthOrThrow(res.code, "appDataFolder read")
            if (!res.isSuccessful) return@use null
            val cfg = parseDriveConfigJson(res.body?.string().orEmpty()) ?: return@use null
            fileId to cfg
        }
    }

    suspend fun saveAppDataConfig(
        accessToken: String,
        config: CarHubDriveAppConfig,
        existingEntryOverride: Pair<String, CarHubDriveAppConfig>? = null,
    ): Boolean {
        val existingEntry = existingEntryOverride ?: runCatching { readAppDataConfig(accessToken) }.getOrNull()
        val existingId = existingEntry?.first.orEmpty()
        val mergedConfig = mergePreservingRemoteFields(existingEntry?.second, config)
        val payloadJson = serializeDriveConfigJson(mergedConfig)
        return if (existingId.isNotBlank()) {
            val url = "https://www.googleapis.com/upload/drive/v3/files/${URLEncoder.encode(existingId, "UTF-8")}?uploadType=media&fields=id"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .patch(payloadJson.toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(req).execute().use { res ->
                checkAuthOrThrow(res.code, "appDataFolder patch")
                res.isSuccessful
            }
        } else {
            val boundary = "carhub_${UUID.randomUUID().toString().replace("-", "")}"
            val metadata = JSONObject().apply {
                put("name", CONFIG_FILE_NAME)
                put("parents", JSONArray().put("appDataFolder"))
            }.toString()
            val bodyStr = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadata).append("\r\n")
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(payloadJson).append("\r\n")
                append("--").append(boundary).append("--\r\n")
            }
            val req = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
                .header("Authorization", "Bearer $accessToken")
                .post(bodyStr.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { res ->
                checkAuthOrThrow(res.code, "appDataFolder create")
                res.isSuccessful
            }
        }
    }

    suspend fun findWorkbookSpreadsheetId(accessToken: String, year: Int): String? {
        val queries = listOf(
            buildWorkbookSearchQuery(year),
            "name contains '_CarHub' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false",
        )
        for (qRaw in queries) {
            val q = URLEncoder.encode(qRaw, "UTF-8")
            val url = "https://www.googleapis.com/drive/v3/files?spaces=drive&q=$q&orderBy=modifiedTime%20desc&pageSize=5&fields=files(id,name,modifiedTime)"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val foundId = httpClient.newCall(req).execute().use { res ->
                checkAuthOrThrow(res.code, "Drive search")
                if (!res.isSuccessful) return@use ""
                val files = JSONObject(res.body?.string().orEmpty()).optJSONArray("files") ?: return@use ""
                files.optJSONObject(0)?.optString("id", "").orEmpty()
            }
            if (foundId.isNotBlank()) return foundId
        }
        return null
    }

    private fun findOrCreateCarHubFolder(accessToken: String): String? {
        val q = URLEncoder.encode(
            "name = '$DRIVE_FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
            "UTF-8",
        )
        val findReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?spaces=drive&q=$q&pageSize=1&fields=files(id,name)")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val existingId = httpClient.newCall(findReq).execute().use { res ->
            if (!res.isSuccessful) return@use ""
            JSONObject(res.body?.string().orEmpty())
                .optJSONArray("files")
                ?.optJSONObject(0)
                ?.optString("id", "")
                .orEmpty()
        }
        if (existingId.isNotBlank()) return existingId

        val meta = JSONObject().apply {
            put("name", DRIVE_FOLDER_NAME)
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString()
        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(meta.toRequestBody(jsonMediaType))
            .build()
        return httpClient.newCall(createReq).execute().use { res ->
            if (!res.isSuccessful) return@use null
            JSONObject(res.body?.string().orEmpty()).optString("id", "").ifBlank { null }
        }
    }

    suspend fun createWorkbookSpreadsheet(accessToken: String, year: Int): String? {
        val sheetsArr = JSONArray().apply {
            TWELVE_TAB_ORDER.forEach { tab ->
                put(JSONObject().put("properties", JSONObject().put("title", tab)))
            }
        }
        val body = JSONObject().apply {
            put("properties", JSONObject().put("title", "${year}_CarHub"))
            put("sheets", sheetsArr)
        }.toString()
        val req = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets?fields=spreadsheetId")
            .header("Authorization", "Bearer $accessToken")
            .post(body.toRequestBody(jsonMediaType))
            .build()
        val spreadsheetId = httpClient.newCall(req).execute().use { res ->
            checkAuthOrThrow(res.code, "Sheets create")
            if (!res.isSuccessful) return@use ""
            JSONObject(res.body?.string().orEmpty()).optString("spreadsheetId", "").trim()
        }
        if (spreadsheetId.isBlank()) return null

        // Best-effort move into /CarHub folder
        runCatching {
            val folderId = findOrCreateCarHubFolder(accessToken) ?: return@runCatching
            val metaReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(spreadsheetId, "UTF-8")}?fields=parents")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val prevParents = httpClient.newCall(metaReq).execute().use { res ->
                if (!res.isSuccessful) return@use ""
                val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("parents") ?: return@use ""
                (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }.joinToString(",")
            }
            val removeParam = if (prevParents.isNotBlank()) "&removeParents=${URLEncoder.encode(prevParents, "UTF-8")}" else ""
            val moveReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(spreadsheetId, "UTF-8")}?addParents=${URLEncoder.encode(folderId, "UTF-8")}$removeParam&fields=id")
                .header("Authorization", "Bearer $accessToken")
                .patch("{}".toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(moveReq).execute().close()
        }

        return spreadsheetId
    }

    suspend fun pullTwelveTabsViaSheetsApi(
        accessToken: String,
        spreadsheetId: String,
    ): Pair<Set<String>, Map<String, List<List<String>>>>? {
        val metaUrl = "https://sheets.googleapis.com/v4/spreadsheets/${URLEncoder.encode(spreadsheetId, "UTF-8")}?fields=spreadsheetId,sheets.properties.title"
        val metaReq = Request.Builder()
            .url(metaUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val existingTitles = LinkedHashSet<String>()
        val metaOk = httpClient.newCall(metaReq).execute().use { res ->
            checkAuthOrThrow(res.code, "Sheets metadata")
            if (res.code == 404) return null
            if (!res.isSuccessful) {
                throw IllegalStateException("Google Sheets API HTTP ${res.code}")
            }
            val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("sheets") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val title = arr.optJSONObject(i)?.optJSONObject("properties")?.optString("title", "")?.trim().orEmpty()
                if (title.isNotBlank()) existingTitles.add(title)
            }
            true
        }
        if (!metaOk) return null

        val targetTabs = TWELVE_TAB_ORDER.filter { it in existingTitles }
        if (targetTabs.isEmpty()) {
            return existingTitles to emptyMap()
        }

        val rangesQuery = targetTabs.joinToString("&") { tab ->
            "ranges=${URLEncoder.encode("'$tab'", "UTF-8")}"
        }
        val batchUrl = "https://sheets.googleapis.com/v4/spreadsheets/${URLEncoder.encode(spreadsheetId, "UTF-8")}/values:batchGet?$rangesQuery&valueRenderOption=UNFORMATTED_VALUE&dateTimeRenderOption=FORMATTED_STRING"
        val batchReq = Request.Builder()
            .url(batchUrl)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val pulledTabs = httpClient.newCall(batchReq).execute().use { res ->
            checkAuthOrThrow(res.code, "Sheets batchGet")
            if (!res.isSuccessful) {
                throw IllegalStateException("Google Sheets batchGet HTTP ${res.code}")
            }
            parseBatchGetResponse(res.body?.string().orEmpty())
        }
        return existingTitles to pulledTabs
    }

    suspend fun pushTwelveTabsViaSheetsApi(
        accessToken: String,
        spreadsheetId: String,
        existingSheetTitles: Set<String>,
        tabs: Map<String, List<List<String>>>,
        previousRowCounts: Map<String, Int> = emptyMap(),
    ) {
        val missingTabs = tabs.keys.filter { it !in existingSheetTitles }
        if (missingTabs.isNotEmpty()) {
            val reqs = JSONArray().apply {
                missingTabs.forEach { tabName ->
                    put(JSONObject().put("addSheet", JSONObject().put("properties", JSONObject().put("title", tabName))))
                }
            }
            val addReq = Request.Builder()
                .url("https://sheets.googleapis.com/v4/spreadsheets/${URLEncoder.encode(spreadsheetId, "UTF-8")}:batchUpdate")
                .header("Authorization", "Bearer $accessToken")
                .post(JSONObject().put("requests", reqs).toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(addReq).execute().use { res ->
                checkAuthOrThrow(res.code, "Sheets addSheet")
                if (!res.isSuccessful) {
                    throw IllegalStateException("เพิ่มแท็บ Google Sheet ไม่สำเร็จ (HTTP ${res.code})")
                }
            }
        }

        // Write-first: update values starting at A1 BEFORE clearing any trailing rows so
        // another device pulling mid-sync (or a dropped connection) never sees a blank sheet.
        val dataArr = JSONArray().apply {
            tabs.forEach { (tabName, rows) ->
                if (rows.isEmpty()) return@forEach
                val valuesArr = JSONArray().apply {
                    rows.forEach { r ->
                        val rowJson = JSONArray()
                        r.forEach { cell -> rowJson.put(cell) }
                        put(rowJson)
                    }
                }
                put(
                    JSONObject().apply {
                        put("range", "'$tabName'!A1")
                        put("majorDimension", "ROWS")
                        put("values", valuesArr)
                    }
                )
            }
        }
        val updateBody = JSONObject().apply {
            put("valueInputOption", "RAW")
            put("data", dataArr)
        }.toString()
        val updateReq = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/${URLEncoder.encode(spreadsheetId, "UTF-8")}/values:batchUpdate")
            .header("Authorization", "Bearer $accessToken")
            .post(updateBody.toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(updateReq).execute().use { res ->
            checkAuthOrThrow(res.code, "Sheets batchUpdate")
            if (!res.isSuccessful) {
                throw IllegalStateException("บันทึกข้อมูลขึ้น Google Sheet ไม่สำเร็จ (HTTP ${res.code})")
            }
        }

        // Trim only trailing rows beyond the newly written content.
        val trailingClearRanges = JSONArray().apply {
            tabs.forEach { (tabName, rows) ->
                val prevCount = previousRowCounts[tabName] ?: 0
                val newCount = rows.size.coerceAtLeast(1)
                if (prevCount > newCount) {
                    put("'$tabName'!A${newCount + 1}:Z$prevCount")
                }
            }
        }
        if (trailingClearRanges.length() > 0) {
            val clearReq = Request.Builder()
                .url("https://sheets.googleapis.com/v4/spreadsheets/${URLEncoder.encode(spreadsheetId, "UTF-8")}/values:batchClear")
                .header("Authorization", "Bearer $accessToken")
                .post(JSONObject().put("ranges", trailingClearRanges).toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(clearReq).execute().use { res ->
                checkAuthOrThrow(res.code, "Sheets batchClear")
                if (!res.isSuccessful) {
                    throw IllegalStateException("ล้างแถวส่วนเกินบน Google Sheet ไม่สำเร็จ (HTTP ${res.code})")
                }
            }
        }
    }
}
