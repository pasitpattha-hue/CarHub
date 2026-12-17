package com.carhub.app.data.remote

import android.content.Context
import com.carhub.app.domain.OsmRoadContributorEngine
import com.carhub.app.domain.WitnessAndDvrEngine
import com.carhub.app.domain.WitnessCase
import com.carhub.app.domain.WitnessCaseStatus
import com.carhub.app.domain.WitnessLedgerBundle
import com.carhub.app.service.CarHubAutomationPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Hybrid Content-Addressed Sync for 1584 Traffic Witness Evidence (Head Unit <-> Phone):
 * 1) Direct In-Car LAN P2P (`:4186`): fetches only delta blocks & content-addressed blobs over Hotspot/Wi-Fi.
 * 2) User's Own Google Drive (`/CarHub/Witness_Chain/`): uploads/downloads delta blocks & blobs when away from car.
 * Every blob transferred over LAN or Drive is checked with `SHA-256` before entering local storage.
 */
object CarHubWitnessSyncClient {

    const val LAN_SYNC_PORT = 4186
    private const val CARHUB_FOLDER_NAME = "CarHub"
    private const val WITNESS_FOLDER_NAME = "Witness_Chain"
    private const val CHAIN_MANIFEST_FILENAME = "witness_chain.json"
    private const val MAX_CLOUD_VIDEO_BYTES = 30L * 1024L * 1024L
    private val SHA_FILENAME_REGEX = Regex("""^([a-f0-9]{16,64})\.(jpg|mp4)$""")

    private val lanHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val cloudHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    fun startLanPeerServerIfNeeded(context: Context) {
        if (serverSocket != null && serverSocket?.isClosed == false) return
        val appCtx = context.applicationContext
        synchronized(this) {
            if (serverSocket != null && serverSocket?.isClosed == false) return
            val bound = runCatching {
                ServerSocket(LAN_SYNC_PORT, 16, InetAddress.getByName("0.0.0.0"))
            }.getOrNull() ?: return
            serverSocket = bound

            thread(isDaemon = true, name = "carhub-witness-lan") {
                while (!bound.isClosed) {
                    val client = runCatching { bound.accept() }.getOrNull() ?: break
                    thread(isDaemon = true, name = "carhub-witness-lan-conn") {
                        handleLanClient(appCtx, client)
                    }
                }
            }
        }
    }

    private fun handleLanClient(context: Context, socket: Socket) {
        socket.use { conn ->
            conn.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
            val requestLine = reader.readLine().orEmpty()
            val parts = requestLine.split(' ')
            if (parts.size < 2 || parts[0] != "GET") {
                writeHttpText(conn, 405, "Method Not Allowed", "text/plain", "Method Not Allowed")
                return
            }
            // Drain headers
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
            }
            val path = parts[1].substringBefore('?')
            when {
                path == "/carhub-chain/head" -> {
                    val ledger = WitnessAndDvrEngine.loadLedger(context)
                    val json = JSONObject().apply {
                        put("headBlockHash", ledger.headBlockHash)
                        put("blockCount", ledger.blocks.size)
                        put("caseCount", ledger.cases.size)
                    }.toString()
                    writeHttpText(conn, 200, "OK", "application/json; charset=utf-8", json)
                }
                path == "/carhub-chain/ledger" -> {
                    val ledger = WitnessAndDvrEngine.loadLedger(context)
                    writeHttpText(
                        conn,
                        200,
                        "OK",
                        "application/json; charset=utf-8",
                        WitnessAndDvrEngine.serializeLedgerJson(ledger),
                    )
                }
                path.startsWith("/carhub-chain/blob/") -> {
                    val name = path.removePrefix("/carhub-chain/blob/").lowercase()
                    val match = SHA_FILENAME_REGEX.matchEntire(name)
                    if (match == null) {
                        writeHttpText(conn, 400, "Bad Request", "text/plain", "Invalid blob")
                        return
                    }
                    val sha = match.groupValues[1]
                    val ext = match.groupValues[2]
                    val file = WitnessAndDvrEngine.blobFileForSha(context, sha, ext)
                    if (file == null || !file.exists()) {
                        writeHttpText(conn, 404, "Not Found", "text/plain", "Missing blob")
                        return
                    }
                    val mime = if (ext == "mp4") "video/mp4" else "image/jpeg"
                    val out = conn.getOutputStream()
                    val header = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        append("Content-Length: ${file.length()}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(header.toByteArray(Charsets.US_ASCII))
                    file.inputStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                    }
                    out.flush()
                }
                else -> {
                    writeHttpText(conn, 404, "Not Found", "text/plain", "Not Found")
                }
            }
        }
    }

    private fun writeHttpText(
        socket: Socket,
        code: Int,
        reason: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    fun getLocalLanIpAddresses(): List<String> = runCatching {
        buildList {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let(::add)
                    }
                }
            }
        }.distinct()
    }.getOrDefault(emptyList())

    private fun normalizeLanHost(raw: String): String =
        raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore(':')
            .trim()

    private fun downloadVerifiedBlob(
        context: Context,
        request: Request,
        expectedSha: String,
        ext: String,
    ): File? {
        val destFile = WitnessAndDvrEngine.blobFileForSha(context, expectedSha, ext) ?: return null
        if (destFile.exists() && WitnessAndDvrEngine.sha256File(destFile).equals(expectedSha, ignoreCase = true)) {
            return destFile
        }
        val tmp = File(WitnessAndDvrEngine.witnessDir(context), "dl_${UUID.randomUUID().toString().take(8)}.$ext")
        return try {
            val ok = cloudHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val stream = resp.body?.byteStream() ?: return@use false
                FileOutputStream(tmp).use { out ->
                    stream.copyTo(out)
                }
                true
            }
            if (!ok || !tmp.exists()) {
                tmp.delete()
                return null
            }
            if (expectedSha.isNotBlank()) {
                val actual = WitnessAndDvrEngine.sha256File(tmp)
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    tmp.delete()
                    return null
                }
            }
            if (destFile.exists()) destFile.delete()
            tmp.renameTo(destFile)
            destFile
        } catch (_: Throwable) {
            tmp.delete()
            null
        }
    }

    suspend fun syncFromLanPeer(
        context: Context,
        peerHostInput: String,
    ): Result<WitnessLedgerBundle> = withContext(Dispatchers.IO) {
        val cleanHost = normalizeLanHost(peerHostInput)
        if (cleanHost.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("กรุณากรอก IP ของจอรถ (เช่น 192.168.43.1)"))
        }
        runCatching {
            val local = WitnessAndDvrEngine.loadLedger(context)
            val headReq = Request.Builder().url("http://$cleanHost:$LAN_SYNC_PORT/carhub-chain/head").get().build()
            val remoteHead = lanHttpClient.newCall(headReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("เชื่อมต่อ IP $cleanHost:$LAN_SYNC_PORT ไม่สำเร็จ (HTTP ${resp.code})")
                JSONObject(resp.body?.string().orEmpty()).optString("headBlockHash", "")
            }

            if (remoteHead.isNotBlank() &&
                remoteHead == local.headBlockHash &&
                local.cases.all { c ->
                    (c.imageSha256.isBlank() || (c.localImagePath.isNotBlank() && File(c.localImagePath).exists()))
                }
            ) {
                CarHubAutomationPrefs.setHeadUnitLanHost(context, cleanHost)
                return@runCatching local
            }

            val ledgerReq = Request.Builder().url("http://$cleanHost:$LAN_SYNC_PORT/carhub-chain/ledger").get().build()
            val remoteRaw = lanHttpClient.newCall(ledgerReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ดึงสายโซ่ข้อมูลไม่สำเร็จ (HTTP ${resp.code})")
                resp.body?.string().orEmpty()
            }
            val remote = WitnessAndDvrEngine.parseLedgerJson(remoteRaw)
                ?: throw IllegalStateException("ข้อมูล Hash-Chain จากจอรถไม่ถูกต้อง")
            if (!WitnessAndDvrEngine.verifyBlockChain(remote.blocks)) {
                throw IllegalStateException("ตรวจพบ Hash-Chain จากจอรถไม่ผ่านการยืนยัน SHA-256")
            }

            val nodeId = CarHubAutomationPrefs.getOrCreateWitnessDeviceNodeId(context)
            val merged = WitnessAndDvrEngine.mergeLedgers(local, remote, nodeId)
            val hydratedCases = merged.cases.map { c ->
                var next = c
                if (next.imageSha256.isNotBlank() && (next.localImagePath.isBlank() || !File(next.localImagePath).exists())) {
                    val imgReq = Request.Builder()
                        .url("http://$cleanHost:$LAN_SYNC_PORT/carhub-chain/blob/${next.imageSha256}.jpg")
                        .get()
                        .build()
                    val imgFile = downloadVerifiedBlob(context, imgReq, next.imageSha256, "jpg")
                    if (imgFile != null) {
                        next = next.copy(
                            localImagePath = imgFile.absolutePath,
                            status = if (next.status == WitnessCaseStatus.CAPTURED_ON_CAR) WitnessCaseStatus.SYNCED_READY else next.status,
                            chainVerified = true,
                        )
                    }
                }
                if (next.videoSha256.isNotBlank() && (next.localVideoPath.isBlank() || !File(next.localVideoPath).exists())) {
                    val vidReq = Request.Builder()
                        .url("http://$cleanHost:$LAN_SYNC_PORT/carhub-chain/blob/${next.videoSha256}.mp4")
                        .get()
                        .build()
                    val vidFile = downloadVerifiedBlob(context, vidReq, next.videoSha256, "mp4")
                    if (vidFile != null) {
                        next = next.copy(localVideoPath = vidFile.absolutePath, chainVerified = true)
                    }
                }
                next
            }
            val finalBundle = merged.copy(cases = hydratedCases)
            WitnessAndDvrEngine.saveLedger(context, finalBundle)
            CarHubAutomationPrefs.setHeadUnitLanHost(context, cleanHost)
            finalBundle
        }
    }

    private fun findFolderId(accessToken: String, name: String, parentId: String? = null): String? {
        val qRaw = if (parentId != null) {
            "name = '$name' and mimeType = 'application/vnd.google-apps.folder' and '$parentId' in parents and trashed = false"
        } else {
            "name = '$name' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        }
        val q = URLEncoder.encode(qRaw, "UTF-8")
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?spaces=drive&q=$q&pageSize=1&fields=files(id)")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return cloudHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            JSONObject(resp.body?.string().orEmpty())
                .optJSONArray("files")
                ?.optJSONObject(0)
                ?.optString("id", "")
                ?.ifBlank { null }
        }
    }

    private fun findOrCreateFolderId(accessToken: String, name: String, parentId: String? = null): String? {
        findFolderId(accessToken, name, parentId)?.let { return it }
        val meta = JSONObject().apply {
            put("name", name)
            put("mimeType", "application/vnd.google-apps.folder")
            if (parentId != null) put("parents", JSONArray().put(parentId))
        }.toString()
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(meta.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return cloudHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            JSONObject(resp.body?.string().orEmpty()).optString("id", "").ifBlank { null }
        }
    }

    private fun findDriveFileInFolder(accessToken: String, name: String, folderId: String): String? {
        val q = URLEncoder.encode("name = '$name' and '$folderId' in parents and trashed = false", "UTF-8")
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?spaces=drive&q=$q&pageSize=1&fields=files(id)")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return cloudHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            JSONObject(resp.body?.string().orEmpty())
                .optJSONArray("files")
                ?.optJSONObject(0)
                ?.optString("id", "")
                ?.ifBlank { null }
        }
    }

    private fun uploadMultipartBinaryToDrive(
        accessToken: String,
        folderId: String,
        filename: String,
        mimeType: String,
        bytes: ByteArray,
    ): String? {
        val boundary = "carhub_blob_${UUID.randomUUID().toString().replace("-", "")}"
        val metadataJson = JSONObject().apply {
            put("name", filename)
            put("parents", JSONArray().put(folderId))
        }.toString()
        val bos = ByteArrayOutputStream(bytes.size + 512)
        bos.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
        bos.write(metadataJson.toByteArray(Charsets.UTF_8))
        bos.write("\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
        bos.write(bytes)
        bos.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))

        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(bos.toByteArray().toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            .build()
        return cloudHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            JSONObject(resp.body?.string().orEmpty()).optString("id", "").ifBlank { null }
        }
    }

    private fun saveDriveJsonFile(
        accessToken: String,
        folderId: String,
        existingFileId: String?,
        filename: String,
        jsonText: String,
    ) {
        if (!existingFileId.isNullOrBlank()) {
            val req = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files/${URLEncoder.encode(existingFileId, "UTF-8")}?uploadType=media&fields=id")
                .header("Authorization", "Bearer $accessToken")
                .patch(jsonText.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            cloudHttpClient.newCall(req).execute().close()
        } else {
            uploadMultipartBinaryToDrive(
                accessToken = accessToken,
                folderId = folderId,
                filename = filename,
                mimeType = "application/json; charset=utf-8",
                bytes = jsonText.toByteArray(Charsets.UTF_8),
            )
        }
    }

    suspend fun syncViaGoogleDrive(
        context: Context,
        explicitToken: String? = null,
    ): WitnessLedgerBundle = withContext(Dispatchers.IO) {
        val local = WitnessAndDvrEngine.loadLedger(context)
        val token = explicitToken?.takeIf { it.isNotBlank() }
            ?: CarHubGoogleAuthManager.getValidAccessTokenSilently(context)
            ?: return@withContext local

        return@withContext runCatching {
            val carHubFolder = findOrCreateFolderId(token, CARHUB_FOLDER_NAME) ?: return@runCatching local
            val witnessFolder = findOrCreateFolderId(token, WITNESS_FOLDER_NAME, carHubFolder) ?: return@runCatching local

            val existingManifestId = findDriveFileInFolder(token, CHAIN_MANIFEST_FILENAME, witnessFolder)
            val remote = if (!existingManifestId.isNullOrBlank()) {
                val readReq = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(existingManifestId, "UTF-8")}?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                cloudHttpClient.newCall(readReq).execute().use { resp ->
                    if (resp.isSuccessful) WitnessAndDvrEngine.parseLedgerJson(resp.body?.string().orEmpty()) else null
                } ?: WitnessLedgerBundle()
            } else {
                WitnessLedgerBundle()
            }

            val nodeId = CarHubAutomationPrefs.getOrCreateWitnessDeviceNodeId(context)
            val merged = WitnessAndDvrEngine.mergeLedgers(local, remote, nodeId)
            var dirtyRemoteManifest = remote.headBlockHash != merged.headBlockHash

            val syncedCases = merged.cases.map { c ->
                var next = c
                // 1) Upload photo blob if local exists and Drive lacks ID
                if (next.localImagePath.isNotBlank() && next.driveImageFileId.isBlank()) {
                    val imgFile = File(next.localImagePath)
                    if (imgFile.exists() && next.imageSha256.isNotBlank()) {
                        val blobName = "blob_${next.imageSha256}.jpg"
                        val fileId = findDriveFileInFolder(token, blobName, witnessFolder)
                            ?: uploadMultipartBinaryToDrive(token, witnessFolder, blobName, "image/jpeg", imgFile.readBytes())
                        if (!fileId.isNullOrBlank()) {
                            next = next.copy(driveImageFileId = fileId)
                            dirtyRemoteManifest = true
                        }
                    }
                }
                // 2) Upload 20s MP4 clip if local exists and <= 30 MB
                if (next.localVideoPath.isNotBlank() && next.driveVideoFileId.isBlank()) {
                    val vidFile = File(next.localVideoPath)
                    if (vidFile.exists() && vidFile.length() <= MAX_CLOUD_VIDEO_BYTES && next.videoSha256.isNotBlank()) {
                        val blobName = "blob_${next.videoSha256}.mp4"
                        val fileId = findDriveFileInFolder(token, blobName, witnessFolder)
                            ?: uploadMultipartBinaryToDrive(token, witnessFolder, blobName, "video/mp4", vidFile.readBytes())
                        if (!fileId.isNullOrBlank()) {
                            next = next.copy(driveVideoFileId = fileId)
                            dirtyRemoteManifest = true
                        }
                    }
                }
                // 3) Auto-download keyframe photo onto Phone if missing locally & verify SHA-256
                if (next.driveImageFileId.isNotBlank() && (next.localImagePath.isBlank() || !File(next.localImagePath).exists())) {
                    val imgReq = Request.Builder()
                        .url("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(next.driveImageFileId, "UTF-8")}?alt=media")
                        .header("Authorization", "Bearer $token")
                        .get()
                        .build()
                    val downloaded = downloadVerifiedBlob(context, imgReq, next.imageSha256, "jpg")
                    if (downloaded != null) {
                        next = next.copy(
                            localImagePath = downloaded.absolutePath,
                            status = if (next.status == WitnessCaseStatus.CAPTURED_ON_CAR) WitnessCaseStatus.SYNCED_READY else next.status,
                            chainVerified = true,
                        )
                    }
                }
                next
            }

            val finalBundle = merged.copy(cases = syncedCases)
            WitnessAndDvrEngine.saveLedger(context, finalBundle)

            if (dirtyRemoteManifest || existingManifestId == null) {
                saveDriveJsonFile(
                    accessToken = token,
                    folderId = witnessFolder,
                    existingFileId = existingManifestId,
                    filename = CHAIN_MANIFEST_FILENAME,
                    jsonText = WitnessAndDvrEngine.serializeLedgerJson(finalBundle),
                )
            }
            finalBundle
        }.getOrDefault(local)
    }

    suspend fun downloadVideoBlobVerified(
        context: Context,
        case: WitnessCase,
        lanHostHint: String = "",
    ): Result<WitnessCase> = withContext(Dispatchers.IO) {
        if (case.localVideoPath.isNotBlank() && File(case.localVideoPath).exists()) {
            return@withContext Result.success(case)
        }
        val cleanHost = normalizeLanHost(lanHostHint)
        if (cleanHost.isNotBlank() && case.videoSha256.isNotBlank()) {
            val lanReq = Request.Builder()
                .url("http://$cleanHost:$LAN_SYNC_PORT/carhub-chain/blob/${case.videoSha256}.mp4")
                .get()
                .build()
            val lanFile = downloadVerifiedBlob(context, lanReq, case.videoSha256, "mp4")
            if (lanFile != null) {
                val updated = case.copy(localVideoPath = lanFile.absolutePath, chainVerified = true)
                val ledger = WitnessAndDvrEngine.loadLedger(context)
                val nextCases = ledger.cases.map { if (it.id == updated.id) updated else it }
                WitnessAndDvrEngine.saveLedger(context, ledger.copy(cases = nextCases))
                return@withContext Result.success(updated)
            }
        }

        val token = CarHubGoogleAuthManager.getValidAccessTokenSilently(context)
            ?: return@withContext Result.failure(IllegalStateException("กรุณาเข้าสู่ระบบ Gmail หรือต่อ Wi-Fi กับจอรถเพื่อดึงคลิป MP4"))
        if (case.driveVideoFileId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("ยังไม่พบไฟล์คลิป MP4 บน Google Drive"))
        }

        val driveReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(case.driveVideoFileId, "UTF-8")}?alt=media")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val downloaded = downloadVerifiedBlob(context, driveReq, case.videoSha256, "mp4")
            ?: return@withContext Result.failure(IllegalStateException("ดาวน์โหลดคลิปไม่สำเร็จ หรือ SHA-256 ไม่ตรงกับ Block หลักฐาน"))

        val updated = case.copy(localVideoPath = downloaded.absolutePath, chainVerified = true)
        val ledger = WitnessAndDvrEngine.loadLedger(context)
        val nextCases = ledger.cases.map { if (it.id == updated.id) updated else it }
        WitnessAndDvrEngine.saveLedger(context, ledger.copy(cases = nextCases))
        Result.success(updated)
    }

    suspend fun reverseGeocodeRoadAddress(lat: Double, lng: Double): String = withContext(Dispatchers.IO) {
        val fallback = "พิกัด ${"%.5f".format(java.util.Locale.US, lat)}, ${"%.5f".format(java.util.Locale.US, lng)}"
        if (!OsmRoadContributorEngine.let { lat != 0.0 || lng != 0.0 }) return@withContext fallback
        runCatching {
            val url =
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=$lat&lon=$lng&accept-language=th,en"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CarHub-Android/1.4 (+https://github.com/pasitpattha-hue/CarHub)")
                .build()
            lanHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use fallback
                val obj = JSONObject(resp.body?.string().orEmpty())
                val addr = obj.optJSONObject("address")
                if (addr != null) {
                    val parts = listOf(
                        addr.optString("road", "").trim(),
                        addr.optString("suburb", "").trim().ifBlank { addr.optString("quarter", "").trim() },
                        addr.optString("city_district", "").trim().ifBlank { addr.optString("town", "").trim() },
                        addr.optString("state", "").trim().ifBlank { addr.optString("city", "").trim() },
                    ).filter { it.isNotBlank() }
                    if (parts.isNotEmpty()) return@use parts.joinToString(", ")
                }
                obj.optString("display_name", "").trim().take(120).ifBlank { fallback }
            }
        }.getOrDefault(fallback)
    }
}
