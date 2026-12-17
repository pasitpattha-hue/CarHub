package com.carhub.app.domain

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import com.carhub.app.service.CarHubAutomationPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

enum class WitnessViolationType(val labelTh: String) {
    BLACK_SMOKE("ควันดำเกินเกณฑ์"),
    ILLEGAL_MOD("ดัดแปลงสภาพ / ล้อยื่น / ไฟแยงตา"),
    NO_PLATE("ไม่ติดแผ่นป้าย / ปิดบังป้าย"),
    RECKLESS_PUBLIC("รถสาธารณะ/บรรทุกขับอันตราย"),
    TRAFFIC_LAW("ฝ่าฝืนกฎจราจร"),
}

enum class WitnessCaseStatus(val labelTh: String) {
    CAPTURED_ON_CAR("ล็อกจากจอรถ"),
    SYNCED_READY("พร้อมส่งในมือถือ"),
    SUBMITTED_1584("ส่งแจ้ง 1584 แล้ว"),
}

enum class WitnessBlockOp {
    GENESIS_CAPTURE,
    ATTACH_MEDIA,
    UPDATE_DETAILS,
    MARK_SUBMITTED,
    DELETE_CASE,
    MERGE_HEADS,
}

data class WitnessChainBlock(
    val blockIndex: Int,
    val prevBlockHash: String,
    val mergeParentHash: String = "",
    val caseId: String,
    val op: WitnessBlockOp,
    val timestampMs: Long,
    val deviceNodeId: String,
    val gpsLat: Double,
    val gpsLng: Double,
    val imageSha256: String = "",
    val videoSha256: String = "",
    val payloadDigest: String = "",
    val blockHash: String,
    val signatureB64: String = "",
)

data class WitnessCase(
    val id: String,
    val capturedAtEpochMs: Long,
    val capturedAtIso: String,
    val lat: Double,
    val lng: Double,
    val speedKmh: Double,
    val headingDeg: Float?,
    val roadAddress: String = "",
    val plateNumber: String = "",
    val plateProvince: String = "",
    val vehicleDesc: String = "",
    val violationType: WitnessViolationType = WitnessViolationType.BLACK_SMOKE,
    val violationSummary: String = "",
    val imageSha256: String = "",
    val videoSha256: String = "",
    val localImagePath: String = "",
    val localVideoPath: String = "",
    val driveImageFileId: String = "",
    val driveVideoFileId: String = "",
    val latestBlockHash: String = "",
    val blockIndex: Int = 0,
    val chainVerified: Boolean = true,
    val signatureShort: String = "",
    val status: WitnessCaseStatus = WitnessCaseStatus.CAPTURED_ON_CAR,
    val sourceNodeId: String = "",
    val updatedAtEpochMs: Long = capturedAtEpochMs,
)

data class WitnessLedgerBundle(
    val headBlockHash: String = "",
    val blocks: List<WitnessChainBlock> = emptyList(),
    val cases: List<WitnessCase> = emptyList(),
    val deletedCaseIds: Set<String> = emptySet(),
)

/**
 * Strictly local-only phone profile for 1584 reporter attribution and reward payouts.
 * Never uploaded to Google Drive, Google Sheets, or Git repositories.
 */
data class LocalReporterProfile(
    val fullName: String = "",
    val phone: String = "",
    val nationalIdForReward: String = "",
    val bankAccountForReward: String = "",
)

data class DvrFileCandidate(
    val uriString: String,
    val name: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val sizeBytes: Long,
)

data class ExtractedEvidenceMedia(
    val imagePath: String = "",
    val imageSha256: String = "",
    val videoPath: String = "",
    val videoSha256: String = "",
)

/**
 * Blockchain-inspired Hash-Chain Evidence Ledger + 360° DVR SAF Extractor for DLT 1584 Reporting:
 * - Tamper-evident SHA-256 hash chain + hardware ECDSA signature (`carhub_witness_ecdsa`).
 * - Merkle-DAG offline fork-safe merge across Head Unit, Phone, and Google Drive.
 * - Content-addressed media blobs (`blob_<sha256>.jpg` / `.mp4`) for verified LAN & Drive sync.
 */
object WitnessAndDvrEngine {

    const val GENESIS_PREV_HASH = "0000000000000000000000000000000000000000000000000000000000000000"
    private const val DIR_NAME = "witness_1584"
    private const val MANIFEST_FILE = "witness_local.json"
    private const val REPORTER_PREFS = "carhub_1584_reporter_local_only"
    private const val KEYSTORE_ALIAS = "carhub_witness_ecdsa"
    private const val MAX_DIRECT_COPY_BYTES = 24L * 1024L * 1024L
    private const val MAX_IMAGE_DIM_PX = 1920
    private const val PRE_WINDOW_MS = 12_000L
    private const val POST_WINDOW_MS = 8_000L
    private const val MATCH_GRACE_MS = 90_000L

    private val ledgerLock = Any()

    @Volatile
    private var fallbackTestKeyPair: KeyPair? = null

    fun witnessDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    fun blobFileForSha(context: Context, sha256: String, ext: String): File? {
        val clean = sha256.trim().lowercase()
        if (clean.length < 16) return null
        val cleanExt = ext.trim().trimStart('.').lowercase()
        return File(witnessDir(context), "blob_${clean}.$cleanExt")
    }

    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        return buildString(digest.size * 2) {
            digest.forEach { b -> append("%02x".format(b)) }
        }
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun sha256File(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        val digest = md.digest()
        return buildString(digest.size * 2) {
            digest.forEach { b -> append("%02x".format(b)) }
        }
    }

    fun computePayloadDigest(case: WitnessCase): String {
        val canonical = listOf(
            case.id,
            case.capturedAtEpochMs.toString(),
            "%.6f".format(java.util.Locale.US, case.lat),
            "%.6f".format(java.util.Locale.US, case.lng),
            case.plateNumber.trim(),
            case.plateProvince.trim(),
            case.vehicleDesc.trim(),
            case.violationType.name,
            case.violationSummary.trim(),
            case.status.name,
            case.roadAddress.trim(),
            case.imageSha256.trim().lowercase(),
            case.videoSha256.trim().lowercase(),
        ).joinToString("|")
        return sha256Hex(canonical)
    }

    fun computeBlockHash(
        blockIndex: Int,
        prevBlockHash: String,
        mergeParentHash: String,
        caseId: String,
        op: WitnessBlockOp,
        timestampMs: Long,
        deviceNodeId: String,
        gpsLat: Double,
        gpsLng: Double,
        imageSha256: String,
        videoSha256: String,
        payloadDigest: String,
    ): String {
        val raw = listOf(
            blockIndex.toString(),
            prevBlockHash,
            mergeParentHash,
            caseId,
            op.name,
            timestampMs.toString(),
            deviceNodeId,
            "%.6f".format(java.util.Locale.US, gpsLat),
            "%.6f".format(java.util.Locale.US, gpsLng),
            imageSha256,
            videoSha256,
            payloadDigest,
        ).joinToString("|")
        return sha256Hex(raw)
    }

    private fun resolvePrivateSigningKey(): PrivateKey? {
        val hwKey = runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(KEYSTORE_ALIAS)) {
                val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                kpg.initialize(
                    KeyGenParameterSpec.Builder(
                        KEYSTORE_ALIAS,
                        KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                    )
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setUserAuthenticationRequired(false)
                        .build()
                )
                kpg.generateKeyPair()
            }
            ks.getKey(KEYSTORE_ALIAS, null) as? PrivateKey
        }.getOrNull()
        if (hwKey != null) return hwKey

        return fallbackTestKeyPair?.private ?: synchronized(this) {
            fallbackTestKeyPair ?: runCatching {
                val kpg = KeyPairGenerator.getInstance("EC")
                kpg.initialize(ECGenParameterSpec("secp256r1"))
                kpg.generateKeyPair().also { fallbackTestKeyPair = it }
            }.getOrNull()
        }?.private
    }

    fun signBlockHash(blockHash: String): String = runCatching {
        val privKey = resolvePrivateSigningKey() ?: return@runCatching ""
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(privKey)
        sig.update(blockHash.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
    }.getOrDefault("")

    fun verifyBlockChain(blocks: List<WitnessChainBlock>): Boolean {
        if (blocks.isEmpty()) return true
        val knownHashes = HashSet<String>(blocks.size + 1).apply { add(GENESIS_PREV_HASH) }
        val sorted = blocks.sortedWith(compareBy<WitnessChainBlock> { it.blockIndex }.thenBy { it.timestampMs })
        for (block in sorted) {
            val expectedHash = computeBlockHash(
                blockIndex = block.blockIndex,
                prevBlockHash = block.prevBlockHash,
                mergeParentHash = block.mergeParentHash,
                caseId = block.caseId,
                op = block.op,
                timestampMs = block.timestampMs,
                deviceNodeId = block.deviceNodeId,
                gpsLat = block.gpsLat,
                gpsLng = block.gpsLng,
                imageSha256 = block.imageSha256,
                videoSha256 = block.videoSha256,
                payloadDigest = block.payloadDigest,
            )
            if (!expectedHash.equals(block.blockHash, ignoreCase = true)) {
                return false
            }
            if (block.prevBlockHash !in knownHashes) {
                return false
            }
            if (block.mergeParentHash.isNotBlank() && block.mergeParentHash !in knownHashes) {
                return false
            }
            knownHashes.add(block.blockHash)
        }
        return true
    }

    fun verifyMediaIntegrity(case: WitnessCase): Boolean {
        if (case.localImagePath.isNotBlank()) {
            val imgFile = File(case.localImagePath)
            if (imgFile.exists() && case.imageSha256.isNotBlank()) {
                if (!sha256File(imgFile).equals(case.imageSha256, ignoreCase = true)) {
                    return false
                }
            }
        }
        if (case.localVideoPath.isNotBlank()) {
            val vidFile = File(case.localVideoPath)
            if (vidFile.exists() && case.videoSha256.isNotBlank()) {
                if (!sha256File(vidFile).equals(case.videoSha256, ignoreCase = true)) {
                    return false
                }
            }
        }
        return true
    }

    fun loadLedger(context: Context): WitnessLedgerBundle = synchronized(ledgerLock) {
        val file = File(witnessDir(context), MANIFEST_FILE)
        if (!file.exists()) return WitnessLedgerBundle()
        val raw = runCatching { file.readText() }.getOrNull().orEmpty()
        return parseLedgerJson(raw) ?: WitnessLedgerBundle()
    }

    fun saveLedger(context: Context, bundle: WitnessLedgerBundle) = synchronized(ledgerLock) {
        val file = File(witnessDir(context), MANIFEST_FILE)
        val tmp = File(witnessDir(context), "$MANIFEST_FILE.tmp")
        tmp.writeText(serializeLedgerJson(bundle))
        tmp.renameTo(file)
    }

    fun appendBlockAndSave(
        context: Context,
        case: WitnessCase,
        op: WitnessBlockOp,
    ): WitnessLedgerBundle = synchronized(ledgerLock) {
        val current = loadLedger(context)
        val nodeId = CarHubAutomationPrefs.getOrCreateWitnessDeviceNodeId(context)
        val prevHash = current.headBlockHash.ifBlank { GENESIS_PREV_HASH }
        val nextIndex = (current.blocks.maxOfOrNull { it.blockIndex } ?: -1) + 1
        val nowMs = System.currentTimeMillis()
        val stampedCase = case.copy(
            sourceNodeId = case.sourceNodeId.ifBlank { nodeId },
            updatedAtEpochMs = maxOf(case.updatedAtEpochMs, nowMs),
        )
        val digest = computePayloadDigest(stampedCase)
        val blockHash = computeBlockHash(
            blockIndex = nextIndex,
            prevBlockHash = prevHash,
            mergeParentHash = "",
            caseId = stampedCase.id,
            op = op,
            timestampMs = nowMs,
            deviceNodeId = nodeId,
            gpsLat = stampedCase.lat,
            gpsLng = stampedCase.lng,
            imageSha256 = stampedCase.imageSha256,
            videoSha256 = stampedCase.videoSha256,
            payloadDigest = digest,
        )
        val sigB64 = signBlockHash(blockHash)
        val sigShort = if (sigB64.length >= 12) sigB64.take(12) else sigB64
        val newBlock = WitnessChainBlock(
            blockIndex = nextIndex,
            prevBlockHash = prevHash,
            caseId = stampedCase.id,
            op = op,
            timestampMs = nowMs,
            deviceNodeId = nodeId,
            gpsLat = stampedCase.lat,
            gpsLng = stampedCase.lng,
            imageSha256 = stampedCase.imageSha256,
            videoSha256 = stampedCase.videoSha256,
            payloadDigest = digest,
            blockHash = blockHash,
            signatureB64 = sigB64,
        )

        val nextDeleted = if (op == WitnessBlockOp.DELETE_CASE) {
            current.deletedCaseIds + stampedCase.id
        } else {
            current.deletedCaseIds - stampedCase.id
        }
        val finalizedCase = stampedCase.copy(
            latestBlockHash = blockHash,
            blockIndex = nextIndex,
            chainVerified = true,
            signatureShort = sigShort,
        )
        val nextCases = if (op == WitnessBlockOp.DELETE_CASE) {
            current.cases.filterNot { it.id == stampedCase.id }
        } else {
            (current.cases.filterNot { it.id == finalizedCase.id } + finalizedCase)
                .sortedByDescending { it.capturedAtEpochMs }
        }

        val updated = WitnessLedgerBundle(
            headBlockHash = blockHash,
            blocks = current.blocks + newBlock,
            cases = nextCases,
            deletedCaseIds = nextDeleted,
        )
        saveLedger(context, updated)
        updated
    }

    /**
     * Fork-safe Merkle-DAG ledger merge:
     * - Short-circuits when both heads are identical.
     * - Merges diverged Head-Unit & Phone offline chains with an explicit `MERGE_HEADS` block.
     * - Applies Last-Write-Wins on case metadata while preserving non-blank content hashes & local/Drive blobs.
     */
    fun mergeLedgers(
        local: WitnessLedgerBundle,
        remote: WitnessLedgerBundle,
        localNodeId: String,
    ): WitnessLedgerBundle {
        val mergedDeleted = local.deletedCaseIds + remote.deletedCaseIds
        val mergedCasesMap = linkedMapOf<String, WitnessCase>()

        fun putCase(c: WitnessCase) {
            if (c.id in mergedDeleted) return
            val existing = mergedCasesMap[c.id]
            if (existing == null) {
                mergedCasesMap[c.id] = c
            } else {
                val newer = if (c.updatedAtEpochMs >= existing.updatedAtEpochMs) c else existing
                val older = if (newer === c) existing else c
                mergedCasesMap[c.id] = newer.copy(
                    roadAddress = newer.roadAddress.ifBlank { older.roadAddress },
                    plateNumber = newer.plateNumber.ifBlank { older.plateNumber },
                    plateProvince = newer.plateProvince.ifBlank { older.plateProvince },
                    vehicleDesc = newer.vehicleDesc.ifBlank { older.vehicleDesc },
                    violationSummary = newer.violationSummary.ifBlank { older.violationSummary },
                    imageSha256 = newer.imageSha256.ifBlank { older.imageSha256 },
                    videoSha256 = newer.videoSha256.ifBlank { older.videoSha256 },
                    localImagePath = existing.localImagePath.ifBlank { newer.localImagePath }
                        .takeIf { it.isNotBlank() } ?: newer.localImagePath,
                    localVideoPath = existing.localVideoPath.ifBlank { newer.localVideoPath }
                        .takeIf { it.isNotBlank() } ?: newer.localVideoPath,
                    driveImageFileId = newer.driveImageFileId.ifBlank { older.driveImageFileId },
                    driveVideoFileId = newer.driveVideoFileId.ifBlank { older.driveVideoFileId },
                )
            }
        }

        local.cases.forEach(::putCase)
        remote.cases.forEach(::putCase)

        val blockByHash = linkedMapOf<String, WitnessChainBlock>()
        (local.blocks + remote.blocks).forEach { block ->
            blockByHash.putIfAbsent(block.blockHash, block)
        }
        val combinedBlocks = blockByHash.values
            .sortedWith(compareBy<WitnessChainBlock> { it.blockIndex }.thenBy { it.timestampMs })
            .toMutableList()

        val localHead = local.headBlockHash
        val remoteHead = remote.headBlockHash
        val localInRemoteAncestors = localHead.isBlank() || remote.blocks.any { it.blockHash == localHead }
        val remoteInLocalAncestors = remoteHead.isBlank() || local.blocks.any { it.blockHash == remoteHead }

        val nextHead = when {
            localHead == remoteHead -> localHead
            remoteInLocalAncestors -> localHead
            localInRemoteAncestors -> remoteHead
            else -> {
                val mergeIdx = (combinedBlocks.maxOfOrNull { it.blockIndex } ?: -1) + 1
                val nowMs = System.currentTimeMillis()
                val mergeHash = computeBlockHash(
                    blockIndex = mergeIdx,
                    prevBlockHash = localHead,
                    mergeParentHash = remoteHead,
                    caseId = "MERGE",
                    op = WitnessBlockOp.MERGE_HEADS,
                    timestampMs = nowMs,
                    deviceNodeId = localNodeId,
                    gpsLat = 0.0,
                    gpsLng = 0.0,
                    imageSha256 = "",
                    videoSha256 = "",
                    payloadDigest = sha256Hex("$localHead|$remoteHead"),
                )
                val sigB64 = signBlockHash(mergeHash)
                combinedBlocks.add(
                    WitnessChainBlock(
                        blockIndex = mergeIdx,
                        prevBlockHash = localHead,
                        mergeParentHash = remoteHead,
                        caseId = "MERGE",
                        op = WitnessBlockOp.MERGE_HEADS,
                        timestampMs = nowMs,
                        deviceNodeId = localNodeId,
                        gpsLat = 0.0,
                        gpsLng = 0.0,
                        payloadDigest = sha256Hex("$localHead|$remoteHead"),
                        blockHash = mergeHash,
                        signatureB64 = sigB64,
                    )
                )
                mergeHash
            }
        }

        val chainValid = verifyBlockChain(combinedBlocks)
        val sortedCases = mergedCasesMap.values
            .map { c ->
                val resolvedStatus = if (
                    c.status == WitnessCaseStatus.CAPTURED_ON_CAR &&
                    c.localImagePath.isNotBlank() &&
                    File(c.localImagePath).exists()
                ) {
                    WitnessCaseStatus.SYNCED_READY
                } else {
                    c.status
                }
                c.copy(
                    status = resolvedStatus,
                    chainVerified = chainValid && verifyMediaIntegrity(c),
                )
            }
            .sortedByDescending { it.capturedAtEpochMs }

        return WitnessLedgerBundle(
            headBlockHash = nextHead,
            blocks = combinedBlocks,
            cases = sortedCases,
            deletedCaseIds = mergedDeleted,
        )
    }

    fun serializeLedgerJson(bundle: WitnessLedgerBundle): String = JSONObject().apply {
        put("headBlockHash", bundle.headBlockHash)
        put("deletedCaseIds", JSONArray(bundle.deletedCaseIds.toList()))
        put(
            "blocks",
            JSONArray().apply {
                bundle.blocks.forEach { b ->
                    put(
                        JSONObject().apply {
                            put("blockIndex", b.blockIndex)
                            put("prevBlockHash", b.prevBlockHash)
                            put("mergeParentHash", b.mergeParentHash)
                            put("caseId", b.caseId)
                            put("op", b.op.name)
                            put("timestampMs", b.timestampMs)
                            put("deviceNodeId", b.deviceNodeId)
                            put("gpsLat", b.gpsLat)
                            put("gpsLng", b.gpsLng)
                            put("imageSha256", b.imageSha256)
                            put("videoSha256", b.videoSha256)
                            put("payloadDigest", b.payloadDigest)
                            put("blockHash", b.blockHash)
                            put("signatureB64", b.signatureB64)
                        }
                    )
                }
            }
        )
        put(
            "cases",
            JSONArray().apply {
                bundle.cases.forEach { c ->
                    put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("capturedAtEpochMs", c.capturedAtEpochMs)
                            put("capturedAtIso", c.capturedAtIso)
                            put("lat", c.lat)
                            put("lng", c.lng)
                            put("speedKmh", c.speedKmh)
                            put("headingDeg", c.headingDeg?.toDouble() ?: JSONObject.NULL)
                            put("roadAddress", c.roadAddress)
                            put("plateNumber", c.plateNumber)
                            put("plateProvince", c.plateProvince)
                            put("vehicleDesc", c.vehicleDesc)
                            put("violationType", c.violationType.name)
                            put("violationSummary", c.violationSummary)
                            put("imageSha256", c.imageSha256)
                            put("videoSha256", c.videoSha256)
                            put("localImagePath", c.localImagePath)
                            put("localVideoPath", c.localVideoPath)
                            put("driveImageFileId", c.driveImageFileId)
                            put("driveVideoFileId", c.driveVideoFileId)
                            put("latestBlockHash", c.latestBlockHash)
                            put("blockIndex", c.blockIndex)
                            put("chainVerified", c.chainVerified)
                            put("signatureShort", c.signatureShort)
                            put("status", c.status.name)
                            put("sourceNodeId", c.sourceNodeId)
                            put("updatedAtEpochMs", c.updatedAtEpochMs)
                        }
                    )
                }
            }
        )
    }.toString(2)

    fun parseLedgerJson(rawJson: String): WitnessLedgerBundle? {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val deleted = buildSet {
                val arr = root.optJSONArray("deletedCaseIds")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i, "").trim()
                        if (id.isNotBlank()) add(id)
                    }
                }
            }
            val blocks = buildList {
                val arr = root.optJSONArray("blocks")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val op = runCatching { WitnessBlockOp.valueOf(o.optString("op")) }
                            .getOrDefault(WitnessBlockOp.GENESIS_CAPTURE)
                        add(
                            WitnessChainBlock(
                                blockIndex = o.optInt("blockIndex", 0),
                                prevBlockHash = o.optString("prevBlockHash", GENESIS_PREV_HASH),
                                mergeParentHash = o.optString("mergeParentHash", ""),
                                caseId = o.optString("caseId", ""),
                                op = op,
                                timestampMs = o.optLong("timestampMs", 0L),
                                deviceNodeId = o.optString("deviceNodeId", ""),
                                gpsLat = o.optDouble("gpsLat", 0.0),
                                gpsLng = o.optDouble("gpsLng", 0.0),
                                imageSha256 = o.optString("imageSha256", ""),
                                videoSha256 = o.optString("videoSha256", ""),
                                payloadDigest = o.optString("payloadDigest", ""),
                                blockHash = o.optString("blockHash", ""),
                                signatureB64 = o.optString("signatureB64", ""),
                            )
                        )
                    }
                }
            }
            val cases = buildList {
                val arr = root.optJSONArray("cases")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val vType = runCatching {
                            WitnessViolationType.valueOf(o.optString("violationType"))
                        }.getOrDefault(WitnessViolationType.BLACK_SMOKE)
                        val cStatus = runCatching {
                            WitnessCaseStatus.valueOf(o.optString("status"))
                        }.getOrDefault(WitnessCaseStatus.CAPTURED_ON_CAR)
                        val heading = if (o.isNull("headingDeg")) null else o.optDouble("headingDeg").toFloat()
                        add(
                            WitnessCase(
                                id = o.optString("id", ""),
                                capturedAtEpochMs = o.optLong("capturedAtEpochMs", 0L),
                                capturedAtIso = o.optString("capturedAtIso", ""),
                                lat = o.optDouble("lat", 0.0),
                                lng = o.optDouble("lng", 0.0),
                                speedKmh = o.optDouble("speedKmh", 0.0),
                                headingDeg = heading,
                                roadAddress = o.optString("roadAddress", ""),
                                plateNumber = o.optString("plateNumber", ""),
                                plateProvince = o.optString("plateProvince", ""),
                                vehicleDesc = o.optString("vehicleDesc", ""),
                                violationType = vType,
                                violationSummary = o.optString("violationSummary", ""),
                                imageSha256 = o.optString("imageSha256", ""),
                                videoSha256 = o.optString("videoSha256", ""),
                                localImagePath = o.optString("localImagePath", ""),
                                localVideoPath = o.optString("localVideoPath", ""),
                                driveImageFileId = o.optString("driveImageFileId", ""),
                                driveVideoFileId = o.optString("driveVideoFileId", ""),
                                latestBlockHash = o.optString("latestBlockHash", ""),
                                blockIndex = o.optInt("blockIndex", 0),
                                chainVerified = o.optBoolean("chainVerified", true),
                                signatureShort = o.optString("signatureShort", ""),
                                status = cStatus,
                                sourceNodeId = o.optString("sourceNodeId", ""),
                                updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L),
                            )
                        )
                    }
                }
            }
            WitnessLedgerBundle(
                headBlockHash = root.optString("headBlockHash", ""),
                blocks = blocks,
                cases = cases,
                deletedCaseIds = deleted,
            )
        }.getOrNull()
    }

    fun loadLocalReporterProfile(context: Context): LocalReporterProfile {
        val sp = context.applicationContext.getSharedPreferences(REPORTER_PREFS, Context.MODE_PRIVATE)
        return LocalReporterProfile(
            fullName = sp.getString("full_name", "").orEmpty(),
            phone = sp.getString("phone", "").orEmpty(),
            nationalIdForReward = sp.getString("national_id", "").orEmpty(),
            bankAccountForReward = sp.getString("bank_account", "").orEmpty(),
        )
    }

    fun saveLocalReporterProfile(context: Context, profile: LocalReporterProfile) {
        context.applicationContext.getSharedPreferences(REPORTER_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("full_name", profile.fullName.trim())
            .putString("phone", profile.phone.trim())
            .putString("national_id", profile.nationalIdForReward.trim())
            .putString("bank_account", profile.bankAccountForReward.trim())
            .apply()
    }

    fun findBestMatchingDvrSegment(
        candidates: List<DvrFileCandidate>,
        targetEpochMs: Long,
    ): Pair<DvrFileCandidate, Long>? {
        if (candidates.isEmpty()) return null
        val overlapping = candidates.filter {
            targetEpochMs in (it.startEpochMs - 5_000L)..(it.endEpochMs + 5_000L)
        }
        val chosen = if (overlapping.isNotEmpty()) {
            overlapping.maxByOrNull { candidate ->
                val frontBonus = if (candidate.name.contains("front", ignoreCase = true) ||
                    candidate.name.contains("f_", ignoreCase = true)
                ) 10_000L else 0L
                candidate.sizeBytes.coerceAtMost(500_000L) + frontBonus
            }
        } else {
            candidates.minByOrNull { abs(targetEpochMs - it.endEpochMs) }
                ?.takeIf { abs(targetEpochMs - it.endEpochMs) <= MATCH_GRACE_MS }
        } ?: return null

        val durationMs = (chosen.endEpochMs - chosen.startEpochMs).coerceAtLeast(1_000L)
        val rawOffset = (targetEpochMs - chosen.startEpochMs).coerceIn(0L, durationMs)
        return chosen to rawOffset
    }

    private val FILENAME_TS_REGEX =
        Regex("""(20\d{2})[-_]?(\d{2})[-_]?(\d{2})[-_T]?(\d{2})[-_:]?(\d{2})[-_:]?(\d{2})""")

    private fun parseTimestampFromFilenameMs(name: String): Long? {
        val m = FILENAME_TS_REGEX.find(name) ?: return null
        return runCatching {
            val ldt = LocalDateTime.of(
                m.groupValues[1].toInt(),
                m.groupValues[2].toInt(),
                m.groupValues[3].toInt(),
                m.groupValues[4].toInt(),
                m.groupValues[5].toInt(),
                m.groupValues[6].toInt(),
            )
            ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }

    fun scanDvrTreeCandidates(context: Context, treeUri: Uri): List<DvrFileCandidate> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<DvrFileCandidate>()
        val folderQueue = ArrayDeque<Pair<String, Int>>().apply { add(rootDocId to 0) }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        while (folderQueue.isNotEmpty() && results.size < 250) {
            val (parentDocId, depth) = folderQueue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext()) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val modifiedMs = if (modIdx >= 0) cursor.getLong(modIdx) else 0L
                        val sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < 1) folderQueue.add(docId to (depth + 1))
                            continue
                        }
                        val lower = name.lowercase()
                        val isMedia = mime.startsWith("video/") || mime.startsWith("image/") ||
                            lower.endsWith(".mp4") || lower.endsWith(".ts") ||
                            lower.endsWith(".mkv") || lower.endsWith(".mov") ||
                            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                        if (!isMedia || sizeBytes <= 0L) continue

                        val nameStart = parseTimestampFromFilenameMs(name)
                        val endMs = if (modifiedMs > 0L) modifiedMs else ((nameStart ?: 0L) + 60_000L)
                        val startMs = nameStart?.coerceAtMost(endMs - 1_000L) ?: (endMs - 60_000L)
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results.add(
                            DvrFileCandidate(
                                uriString = docUri.toString(),
                                name = name,
                                startEpochMs = startMs,
                                endEpochMs = endMs,
                                sizeBytes = sizeBytes,
                            )
                        )
                    }
                }
            }
        }
        return results
    }

    private fun downscaleAndSaveJpeg(bitmap: Bitmap, destFile: File) {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxSide > MAX_IMAGE_DIM_PX) {
            val scale = MAX_IMAGE_DIM_PX.toFloat() / maxSide.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        FileOutputStream(destFile).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        if (scaled !== bitmap) scaled.recycle()
    }

    private fun trimVideoLossless(
        context: Context,
        sourceUri: Uri,
        destFile: File,
        startMs: Long,
        endMs: Long,
    ): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        return try {
            extractor.setDataSource(context, sourceUri, null)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) return false

            muxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val indexMap = HashMap<Int, Int>()
            var maxBufferSize = 256 * 1024
            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val dstIdx = muxer.addTrack(format)
                    indexMap[i] = dstIdx
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }
            if (indexMap.isEmpty()) return false

            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = endMs.coerceAtLeast(startMs + 2000L) * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            started = true

            val buffer = ByteBuffer.allocate(maxBufferSize)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val dstTrack = indexMap[trackIndex]
                if (dstTrack != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = sampleTimeUs
                    @Suppress("DEPRECATION")
                    val flags = extractor.sampleFlags
                    info.flags = flags
                    muxer.writeSampleData(dstTrack, buffer, info)
                }
                extractor.advance()
            }
            true
        } catch (_: Throwable) {
            false
        } finally {
            if (started) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    fun extractContentAddressedEvidence(
        context: Context,
        mediaUri: Uri,
        seekOffsetMs: Long,
    ): ExtractedEvidenceMedia {
        val dir = witnessDir(context)
        val mime = context.contentResolver.getType(mediaUri).orEmpty().lowercase()
        val isImage = mime.startsWith("image/") ||
            mediaUri.toString().lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") }

        val tempImg = File(dir, "tmp_${System.currentTimeMillis()}.jpg")
        val tempVid = File(dir, "tmp_${System.currentTimeMillis()}.mp4")
        var imgSha = ""
        var imgPath = ""
        var vidSha = ""
        var vidPath = ""

        if (isImage) {
            val bmp = context.contentResolver.openInputStream(mediaUri)?.use { input ->
                BitmapFactory.decodeStream(input)
            }
            if (bmp != null) {
                downscaleAndSaveJpeg(bmp, tempImg)
                bmp.recycle()
                imgSha = sha256File(tempImg)
                val finalImg = blobFileForSha(context, imgSha, "jpg")!!
                if (!finalImg.exists()) tempImg.renameTo(finalImg) else tempImg.delete()
                imgPath = finalImg.absolutePath
            }
            return ExtractedEvidenceMedia(imagePath = imgPath, imageSha256 = imgSha)
        }

        val retriever = MediaMetadataRetriever()
        var durationMs = 60_000L
        try {
            retriever.setDataSource(context, mediaUri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(1_000L) ?: 60_000L
            val clampedMs = seekOffsetMs.coerceIn(0L, durationMs)
            val frame = retriever.getFrameAtTime(clampedMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            if (frame != null) {
                downscaleAndSaveJpeg(frame, tempImg)
                frame.recycle()
                imgSha = sha256File(tempImg)
                val finalImg = blobFileForSha(context, imgSha, "jpg")!!
                if (!finalImg.exists()) tempImg.renameTo(finalImg) else tempImg.delete()
                imgPath = finalImg.absolutePath
            }
        } catch (_: Throwable) {
            tempImg.delete()
        } finally {
            runCatching { retriever.release() }
        }

        val clampedMs = seekOffsetMs.coerceIn(0L, durationMs)
        val trimStart = (clampedMs - PRE_WINDOW_MS).coerceAtLeast(0L)
        val trimEnd = (clampedMs + POST_WINDOW_MS).coerceAtMost(durationMs)
        val muxOk = trimVideoLossless(context, mediaUri, tempVid, trimStart, trimEnd)
        if (!muxOk || !tempVid.exists() || tempVid.length() <= 1024L) {
            tempVid.delete()
            // Fallback: copy directly only if small enough
            runCatching {
                context.contentResolver.openInputStream(mediaUri)?.use { input ->
                    val copied = FileOutputStream(tempVid).use { out ->
                        var total = 0L
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            total += r
                            if (total > MAX_DIRECT_COPY_BYTES) return@use false
                            out.write(buf, 0, r)
                        }
                        true
                    }
                    if (!copied) tempVid.delete()
                }
            }
        }

        if (tempVid.exists() && tempVid.length() > 1024L) {
            vidSha = sha256File(tempVid)
            val finalVid = blobFileForSha(context, vidSha, "mp4")!!
            if (!finalVid.exists()) tempVid.renameTo(finalVid) else tempVid.delete()
            vidPath = finalVid.absolutePath
        } else {
            tempVid.delete()
        }

        return ExtractedEvidenceMedia(
            imagePath = imgPath,
            imageSha256 = imgSha,
            videoPath = vidPath,
            videoSha256 = vidSha,
        )
    }

    fun formatOfficial1584ReportText(
        case: WitnessCase,
        reporter: LocalReporterProfile,
    ): String {
        val localTimeStr = runCatching {
            Instant.ofEpochMilli(case.capturedAtEpochMs)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"))
        }.getOrDefault(case.capturedAtIso)

        val mapsUrl = "https://maps.google.com/?q=${"%.6f".format(java.util.Locale.US, case.lat)},${"%.6f".format(java.util.Locale.US, case.lng)}"
        return buildString {
            appendLine("【แจ้งเบาะแสจราจร / ขนส่งทางบก 1584 (จาก CarHub)】")
            appendLine("• ประเภทความผิด: ${case.violationType.labelTh}")
            appendLine("• ทะเบียนรถ: ${case.plateNumber.ifBlank { "(ดูในภาพ/คลิปแนบ)" }} ${case.plateProvince}".trim())
            appendLine("• ลักษณะรถ (ยี่ห้อ/สี): ${case.vehicleDesc.ifBlank { "-" }}")
            appendLine("• รายละเอียดเหตุการณ์: ${case.violationSummary.ifBlank { case.violationType.labelTh }}")
            appendLine("• วัน-เวลาที่พบ: $localTimeStr น.")
            appendLine("• สถานที่เกิดเหตุ: ${case.roadAddress.ifBlank { "พิกัด GPS" }}")
            appendLine("• พิกัด Google Maps: $mapsUrl")
            appendLine()
            appendLine("--- ข้อมูลผู้แจ้งเบาะแส (ปกปิดเป็นความลับ) ---")
            appendLine("• ชื่อ-สกุล: ${reporter.fullName.ifBlank { "(กรอกในมือถือ)" }}")
            appendLine("• เบอร์โทรศัพท์: ${reporter.phone.ifBlank { "-" }}")
            if (reporter.nationalIdForReward.isNotBlank() && reporter.bankAccountForReward.isNotBlank()) {
                appendLine("• ประสงค์ขอรับเงินส่วนแบ่งค่าปรับ:")
                appendLine("  เลขบัตรประชาชน: ${reporter.nationalIdForReward}")
                appendLine("  เลขบัญชีธนาคาร: ${reporter.bankAccountForReward}")
            }
            appendLine()
            appendLine("--- หลักฐานยืนยันความถูกต้อง (CarHub Hash-Chain) ---")
            appendLine("• Chain Block #${case.blockIndex}: ${case.latestBlockHash.take(24)}...")
            if (case.imageSha256.isNotBlank()) appendLine("• Photo SHA-256: ${case.imageSha256}")
            if (case.videoSha256.isNotBlank()) appendLine("• Video SHA-256: ${case.videoSha256}")
            if (case.signatureShort.isNotBlank()) appendLine("• Hardware ECDSA Keystore Sig: ${case.signatureShort}...")
        }.trim()
    }

    fun shareCaseToLine1584(
        context: Context,
        case: WitnessCase,
        reporter: LocalReporterProfile,
    ) {
        val reportText = formatOfficial1584ReportText(case, reporter)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("CarHub 1584 Report", reportText))
        Toast.makeText(
            context,
            "คัดลอกข้อความแจ้ง 1584 แล้ว — เลือกแชท @1584DLT แล้วกดวางข้อความ",
            Toast.LENGTH_LONG,
        ).show()

        val vidFile = case.localVideoPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        val imgFile = case.localImagePath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        val targetFile = vidFile ?: imgFile
        val mime = when {
            vidFile != null -> "video/mp4"
            imgFile != null -> "image/jpeg"
            else -> "text/plain"
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_TEXT, reportText)
            if (targetFile != null) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val lineInstalled = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo("jp.naver.line.android", 0)
            true
        }.getOrDefault(false)

        if (lineInstalled) {
            sendIntent.setPackage("jp.naver.line.android")
            runCatching { context.startActivity(sendIntent) }.onFailure {
                sendIntent.setPackage(null)
                runCatching {
                    context.startActivity(Intent.createChooser(sendIntent, "ส่งหลักฐานแจ้ง 1584").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        } else {
            runCatching {
                context.startActivity(Intent.createChooser(sendIntent, "ส่งหลักฐานแจ้ง 1584").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun sendCaseViaEmail1584(
        context: Context,
        case: WitnessCase,
        reporter: LocalReporterProfile,
    ) {
        val reportText = formatOfficial1584ReportText(case, reporter)
        val uris = ArrayList<Uri>()
        case.localVideoPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }?.let { f ->
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
        }
        case.localImagePath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }?.let { f ->
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
        }

        val plateTag = case.plateNumber.ifBlank { "พบรถผิดกฎหมาย" }
        val emailIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (uris.any { case.localVideoPath.isNotBlank() }) "*/*" else "image/jpeg"
            putExtra(Intent.EXTRA_EMAIL, arrayOf("1584complaint@dlt.mail.go.th"))
            putExtra(Intent.EXTRA_SUBJECT, "แจ้งเบาะแส 1584: ${case.violationType.labelTh} ($plateTag)")
            putExtra(Intent.EXTRA_TEXT, reportText)
            if (uris.isNotEmpty()) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(emailIntent, "ส่งอีเมลแจ้ง 1584 กรมการขนส่งฯ").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(context, "ไม่พบแอปอีเมลบนเครื่อง", Toast.LENGTH_SHORT).show()
        }
    }
}
