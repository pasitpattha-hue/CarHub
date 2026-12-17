package com.carhub.app.data.remote

import android.content.Context
import android.os.Build
import android.util.Base64
import com.carhub.app.BuildConfig
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.roundMoney
import com.carhub.app.domain.WitnessViolationType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

data class ScannedMaintenanceItem(
    val title: String,
    val category: MaintenanceCategory,
    val partsCost: Double,
    val laborCost: Double,
    val suggestedIntervalKm: Double?,
    val suggestedIntervalMonths: Int?,
    val note: String = "",
)

data class ScannedMaintenanceReceipt(
    val date: String,
    val odoKm: Double?,
    val workshop: String,
    val items: List<ScannedMaintenanceItem>,
)

data class ScannedInsurancePolicy(
    val docType: EmergencyDocType,
    val title: String,
    val policyNumber: String,
    val provider: String,
    val hotlinePhone: String,
    val startDate: String,
    val expiryDate: String,
    val premiumAmount: Double,
    val coverageSummary: String,
)

data class ScannedTrafficViolation(
    val plateNumber: String,
    val plateProvince: String,
    val vehicleDesc: String,
    val violationType: WitnessViolationType,
    val violationSummary: String,
)

/**
 * Google AI Studio (Gemini API) integration for CarHub Android:
 * - Resolves API key from user preferences first, then local `.env`-injected BuildConfig.GEMINI_API_KEY.
 * - Uses `gemini-2.5-flash` with automatic fallback to `gemini-2.5-flash-lite`.
 * - Supports OBD-II DTC analysis, receipt photo line-item scanning, insurance policy (Image/PDF) scanning,
 *   and emergency claim / incident guidance grounded in saved policies.
 */
object CarHubGeminiService {
    private const val PREFS_NAME = "carhub_gemini_prefs"
    private const val KEY_RUNTIME_API_KEY = "gemini_api_key"
    private const val PRIMARY_MODEL = "gemini-2.5-flash"
    private const val FALLBACK_MODEL = "gemini-2.5-flash-lite"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun getConfiguredApiKey(context: Context): String {
        val prefsKey = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RUNTIME_API_KEY, "")
            .orEmpty()
            .trim()
        if (prefsKey.isNotBlank() && prefsKey != "MY_GEMINI_API_KEY") {
            return prefsKey
        }
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return ""
        }
        val buildKey = BuildConfig.GEMINI_API_KEY.trim()
        return if (buildKey.isNotBlank() && buildKey != "MY_GEMINI_API_KEY") {
            buildKey
        } else {
            ""
        }
    }

    fun setRuntimeApiKey(context: Context, apiKey: String) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RUNTIME_API_KEY, apiKey.trim())
            .apply()
    }

    fun isConfigured(context: Context): Boolean = getConfiguredApiKey(context).isNotBlank()

    suspend fun explainObdFaultOrMaintenance(
        context: Context,
        vehicleLabel: String,
        odoKm: Double,
        dtcOrTopic: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = getConfiguredApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("ยังไม่ได้ตั้งค่า GEMINI_API_KEY ใน .env หรือหน้าตั้งค่า")
            )
        }

        val prompt = """
            คุณคือผู้เชี่ยวชาญวิเคราะห์รถยนต์และระบบ OBD-II ประจำแอป CarHub
            รถ: $vehicleLabel (เลขไมล์ ${"%.1f".format(odoKm)} km)
            หัวข้อ/รหัส DTC ที่ต้องการวิเคราะห์: $dtcOrTopic
            สรุปสั้น กระชับ เข้าใจง่ายเป็นภาษาไทย 3 หัวข้อ:
            1) สาเหตุหลักที่เป็นไปได้
            2) ความเร่งด่วน (ขับต่อได้หรือไม่)
            3) แนวทางตรวจเช็กและช่วงงบประมาณเบื้องต้นในไทย
        """.trimIndent()

        callGenerateContent(apiKey, PRIMARY_MODEL, prompt)
            .recoverCatching { callGenerateContent(apiKey, FALLBACK_MODEL, prompt).getOrThrow() }
    }

    suspend fun analyzeMaintenanceReceipt(
        context: Context,
        imageBytes: ByteArray,
        mimeType: String,
        vehicleLabel: String,
        currentOdoKm: Double,
        fallbackDate: String = LocalDate.now().toString(),
    ): Result<ScannedMaintenanceReceipt> = withContext(Dispatchers.IO) {
        val apiKey = getConfiguredApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("ยังไม่ได้ตั้งค่า GEMINI_API_KEY ในหน้าตั้งค่า")
            )
        }
        val prompt = """
            อ่านใบเสร็จ/บิลซ่อมรถหรือล้างรถสำหรับรถ "$vehicleLabel" (เลขไมล์อ้างอิง ${"%.0f".format(currentOdoKm)} km)
            แยกเป็นรายการย่อย ๆ ให้ครบทุกบรรทัด และตอบเป็น JSON Object เท่านั้น (ห้ามใส่คำอธิบายนอก JSON):
            {
              "date": "YYYY-MM-DD (ถ้าไม่พบใช้วันที่ $fallbackDate)",
              "odoKm": null หรือตัวเลขเลขไมล์ในบิล,
              "workshop": "ชื่ออู่/ศูนย์/ร้าน",
              "items": [
                {
                  "title": "ชื่อชิ้นส่วนหรืองาน เช่น Engine Coolant, ถ่ายน้ำมันเครื่อง, ปีกนก, ล้างรถ",
                  "category": "เลือก 1 ค่าเท่านั้น: pm_scheduled (บำรุงรักษาตามระยะ PM) | parts_repair (เปลี่ยนอะไหล่/ซ่อมตามอาการ) | care_cleaning (ล้างรถ/ล้างแอร์/ดูแล) | tax_insurance (ตรอ./พ.ร.บ./ประกัน/ภาษี)",
                  "partsCost": ตัวเลขค่าอะไหล่ (บาท),
                  "laborCost": ตัวเลขค่าแรง (บาท ถ้าบิลรวมยอดเดียวใส่ partsCost และ laborCost เป็น 0),
                  "suggestedIntervalKm": null หรือตัวเลขระยะรอบ กม. (เช่น 10000 สำหรับ PM, null สำหรับอะไหล่ซ่อมตามอาการ),
                  "suggestedIntervalMonths": null หรือตัวเลขระยะรอบเดือน (เช่น 6 หรือ 12, null สำหรับซ่อมตามอาการ),
                  "note": "หมายเหตุสั้น ๆ ถ้ามี"
                }
              ]
            }
        """.trimIndent()

        callGenerateContentWithMedia(apiKey, PRIMARY_MODEL, prompt, imageBytes, mimeType)
            .recoverCatching { callGenerateContentWithMedia(apiKey, FALLBACK_MODEL, prompt, imageBytes, mimeType).getOrThrow() }
            .mapCatching { raw -> parseMaintenanceReceiptJson(raw, fallbackDate) }
    }

    suspend fun analyzeInsurancePolicy(
        context: Context,
        fileBytes: ByteArray,
        mimeType: String,
        vehicleLabel: String,
        fallbackDate: String = LocalDate.now().toString(),
    ): Result<ScannedInsurancePolicy> = withContext(Dispatchers.IO) {
        val apiKey = getConfiguredApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("ยังไม่ได้ตั้งค่า GEMINI_API_KEY ในหน้าตั้งค่า")
            )
        }
        val prompt = """
            อ่านเอกสารกรมธรรม์ประกันภัยรถยนต์ หรือ พ.ร.บ. สำหรับรถ "$vehicleLabel"
            ดึงข้อมูลสำคัญและเงื่อนไขความคุ้มครองเพื่อให้เจ้าของรถเปิดดูและให้ AI ช่วยตอบตอนเกิดอุบัติเหตุได้ทันที
            ตอบเป็น JSON Object เท่านั้น:
            {
              "docType": "INSURANCE_CLASS1 | PRB | OTHER",
              "title": "ชื่อแผน/ประเภทประกัน เช่น ประกันชั้น 1 ซ่อมอู่ หรือ พ.ร.บ. รถยนต์",
              "policyNumber": "เลขที่กรมธรรม์",
              "provider": "ชื่อบริษัทประกันภัย",
              "hotlinePhone": "เบอร์สายด่วนแจ้งเหตุ 24 ชม. (ตัวเลขล้วน เช่น 1557)",
              "startDate": "YYYY-MM-DD (ถ้าไม่พบใช้ $fallbackDate)",
              "expiryDate": "YYYY-MM-DD (วันหมดอายุคุ้มครอง)",
              "premiumAmount": ตัวเลขเบี้ยประกันรวม (บาท, ถ้าไม่พบใส่ 0),
              "coverageSummary": "สรุปเงื่อนไขสำคัญเป็นภาษาไทยชัดเจนใน 1 ข้อความ: ทุนประกันภัย/ซ่อมห้างหรืออู่, ค่าเสียหายส่วนแรก (Deductible/Excess), ทรัพย์สิน/ชีวิตบุคคลภายนอก, รถหาย/ไฟไหม้/น้ำท่วม/กระจก, บริการรถยกลากฉุกเฉิน 24 ชม., และข้อยกเว้นสำคัญ"
            }
        """.trimIndent()

        callGenerateContentWithMedia(apiKey, PRIMARY_MODEL, prompt, fileBytes, mimeType)
            .recoverCatching { callGenerateContentWithMedia(apiKey, FALLBACK_MODEL, prompt, fileBytes, mimeType).getOrThrow() }
            .mapCatching { raw -> parseInsurancePolicyJson(raw, fallbackDate) }
    }

    suspend fun askInsuranceIncidentAdvisor(
        context: Context,
        vehicleLabel: String,
        odoKm: Double,
        policies: List<EmergencyDocEntity>,
        incidentDescription: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = getConfiguredApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("ยังไม่ได้ตั้งค่า GEMINI_API_KEY ในหน้าตั้งค่า")
            )
        }
        val policyContext = if (policies.isEmpty()) {
            "ยังไม่มีข้อมูลกรมธรรม์ที่บันทึกไว้ในเครื่อง"
        } else {
            policies.joinToString("\n") { p ->
                "- [${p.docType.name}] ${p.title} | เลขที่: ${p.documentNumber} | บริษัท: ${p.provider} | สายด่วน: ${p.hotlinePhone} | หมดอายุ: ${p.expiryDate} | เงื่อนไข: ${p.note}"
            }
        }
        val prompt = """
            คุณคือผู้ช่วยฉุกเฉินด้านประกันภัยและอุบัติเหตุรถยนต์ประจำแอป CarHub
            รถ: $vehicleLabel (เลขไมล์ ${"%.0f".format(odoKm)} km)
            ข้อมูลกรมธรรม์และเอกสารที่บันทึกไว้ในเครื่อง:
            $policyContext

            เหตุการณ์/ปัญหาที่ผู้ใช้พบ:
            $incidentDescription

            ตอบเป็นภาษาไทยให้ชัดเจน อ่านง่ายทันที ณ จุดเกิดเหตุ 3 หัวข้อ:
            1) สิทธิ์ความคุ้มครอง & ค่าเสียหายส่วนแรก (อ้างอิงจากกรมธรรม์ที่มี)
            2) ขั้นตอนที่ต้องทำทันที (การถ่ายรูป เอกสาร ตำรวจ/เคลม)
            3) เบอร์สายด่วนที่ควรโทรตอนนี้
        """.trimIndent()

        callGenerateContent(apiKey, PRIMARY_MODEL, prompt)
            .recoverCatching { callGenerateContent(apiKey, FALLBACK_MODEL, prompt).getOrThrow() }
    }

    internal fun stripJsonFence(raw: String): String {
        val trimmed = raw.trim()
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(trimmed)
        if (fenced != null) {
            return fenced.groupValues[1].trim()
        }
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }

    internal fun mapCategoryString(raw: String): MaintenanceCategory {
        val v = raw.trim().lowercase()
        return when {
            v == "tax_insurance" || v.contains("tax") || v.contains("insur") || v.contains("prb") ||
                v.contains("ตรอ") || v.contains("พ.ร.บ") || v.contains("ประกัน") || v.contains("ภาษี") ->
                MaintenanceCategory.TAX_INSURANCE
            v == "care_cleaning" || v.contains("care") || v.contains("wash") || v.contains("clean") || v.contains("ล้าง") ->
                MaintenanceCategory.CARE_CLEANING
            v == "parts_repair" || v.contains("part") || v.contains("repair") || v.contains("ซ่อม") || v.contains("อะไหล่") ->
                MaintenanceCategory.PARTS_REPAIR
            else -> MaintenanceCategory.PM_SCHEDULED
        }
    }

    internal fun parseMaintenanceReceiptJson(
        rawText: String,
        fallbackDate: String = LocalDate.now().toString(),
    ): ScannedMaintenanceReceipt {
        val obj = JSONObject(stripJsonFence(rawText))
        val date = obj.optString("date", fallbackDate).take(10).ifBlank { fallbackDate }
        val odoKm = if (obj.isNull("odoKm")) null else obj.optDouble("odoKm").takeIf { it.isFinite() && it > 0.0 }?.let { roundMoney(it) }
        val workshop = obj.optString("workshop", "").trim()
        val arr = obj.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val title = it.optString("title", "").trim()
                if (title.isBlank()) continue
                val parts = roundMoney(it.optDouble("partsCost", 0.0).takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0)
                val labor = roundMoney(it.optDouble("laborCost", 0.0).takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0)
                val km = if (it.isNull("suggestedIntervalKm")) null else it.optDouble("suggestedIntervalKm").takeIf { v -> v.isFinite() && v > 0.0 }
                val months = if (it.isNull("suggestedIntervalMonths")) null else it.optInt("suggestedIntervalMonths").takeIf { v -> v > 0 }
                add(
                    ScannedMaintenanceItem(
                        title = title,
                        category = mapCategoryString(it.optString("category", "pm_scheduled")),
                        partsCost = parts,
                        laborCost = labor,
                        suggestedIntervalKm = km,
                        suggestedIntervalMonths = months,
                        note = it.optString("note", "").trim(),
                    )
                )
            }
        }
        return ScannedMaintenanceReceipt(date = date, odoKm = odoKm, workshop = workshop, items = items)
    }

    internal fun parseInsurancePolicyJson(
        rawText: String,
        fallbackDate: String = LocalDate.now().toString(),
    ): ScannedInsurancePolicy {
        val obj = JSONObject(stripJsonFence(rawText))
        val dtRaw = obj.optString("docType", "INSURANCE_CLASS1").trim().uppercase()
        val docType = when {
            dtRaw.contains("PRB") -> EmergencyDocType.PRB
            dtRaw.contains("INSURANCE") -> EmergencyDocType.INSURANCE_CLASS1
            else -> EmergencyDocType.OTHER
        }
        val title = obj.optString("title", "กรมธรรม์ประกันภัยรถยนต์").trim().ifBlank { "กรมธรรม์ประกันภัยรถยนต์" }
        val policyNo = obj.optString("policyNumber", "").trim()
        val provider = obj.optString("provider", "").trim()
        val hotline = obj.optString("hotlinePhone", "").trim()
        val startDate = obj.optString("startDate", fallbackDate).take(10).ifBlank { fallbackDate }
        val expiryFallback = runCatching { LocalDate.parse(startDate).plusYears(1).toString() }.getOrDefault(fallbackDate)
        val expiryDate = obj.optString("expiryDate", expiryFallback).take(10).ifBlank { expiryFallback }
        val premium = roundMoney(obj.optDouble("premiumAmount", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
        val summary = obj.optString("coverageSummary", "").trim()
        return ScannedInsurancePolicy(
            docType = docType,
            title = title,
            policyNumber = policyNo,
            provider = provider,
            hotlinePhone = hotline,
            startDate = startDate,
            expiryDate = expiryDate,
            premiumAmount = premium,
            coverageSummary = summary,
        )
    }

    suspend fun analyzeTrafficViolationEvidence(
        context: Context,
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        roadAddress: String = "",
        capturedAtIso: String = "",
    ): Result<ScannedTrafficViolation> = withContext(Dispatchers.IO) {
        val apiKey = getConfiguredApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("ยังไม่ได้ตั้งค่า GEMINI_API_KEY ในหน้าตั้งค่า")
            )
        }
        val prompt = """
            คุณคือผู้ช่วยตรวจวิเคราะห์ภาพหลักฐานการจราจรไทยเพื่อประกอบการแจ้งเบาะแสกรมการขนส่งทางบก (1584)
            จงอ่านภาพนี้และตอบกลับเป็น JSON object เท่านั้น (ห้ามใส่ markdown ``` หรือข้อความอื่น)
            ข้อมูลเวลาเกิดเหตุ: $capturedAtIso
            พิกัด/ถนน: $roadAddress

            รูปแบบ JSON:
            {
              "plateNumber": "เช่น 1กข 1234 (ถ้าอ่านไม่ชัดให้เว้นว่าง \"\")",
              "plateProvince": "ชื่อจังหวัดบนป้ายทะเบียน เช่น กรุงเทพมหานคร (ถ้าไม่เห็นให้เว้นว่าง \"\")",
              "vehicleDesc": "ยี่ห้อ/สี/ประเภทรถ เช่น กระบะสีดำ / รถบรรทุกสีขาว / เก๋งสีเทา",
              "violationType": "BLACK_SMOKE | ILLEGAL_MOD | NO_PLATE | RECKLESS_PUBLIC | TRAFFIC_LAW",
              "violationSummary": "สรุปข้อเท็จจริงสั้นๆ 1-2 ประโยคภาษาไทย สำหรับยื่น 1584 (ถ้ามองไม่เห็นทะเบียนชัดให้ระบุด้วย)"
            }
        """.trimIndent()

        val primary = callGenerateContentWithMedia(apiKey, PRIMARY_MODEL, prompt, imageBytes, mimeType)
        val raw = if (primary.isSuccess) primary else callGenerateContentWithMedia(apiKey, FALLBACK_MODEL, prompt, imageBytes, mimeType)
        raw.mapCatching { text -> parseTrafficViolationJson(text) }
    }

    internal fun parseTrafficViolationJson(rawJson: String): ScannedTrafficViolation {
        val cleaned = stripJsonFence(rawJson)
        val obj = JSONObject(cleaned)
        val vType = runCatching {
            WitnessViolationType.valueOf(obj.optString("violationType", "BLACK_SMOKE").trim().uppercase())
        }.getOrDefault(WitnessViolationType.BLACK_SMOKE)
        return ScannedTrafficViolation(
            plateNumber = obj.optString("plateNumber", "").trim(),
            plateProvince = obj.optString("plateProvince", "").trim(),
            vehicleDesc = obj.optString("vehicleDesc", "").trim(),
            violationType = vType,
            violationSummary = obj.optString("violationSummary", "").trim(),
        )
    }

    private fun callGenerateContent(
        apiKey: String,
        model: String,
        prompt: String,
    ): Result<String> = executeGeminiRequest(
        apiKey = apiKey,
        model = model,
        parts = JSONArray().put(JSONObject().put("text", prompt)),
    )

    private fun callGenerateContentWithMedia(
        apiKey: String,
        model: String,
        prompt: String,
        mediaBytes: ByteArray,
        mimeType: String,
    ): Result<String> {
        val b64 = Base64.encodeToString(mediaBytes, Base64.NO_WRAP)
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", mimeType)
                        .put("data", b64),
                )
            )
        return executeGeminiRequest(apiKey = apiKey, model = model, parts = parts)
    }

    private fun executeGeminiRequest(
        apiKey: String,
        model: String,
        parts: JSONArray,
    ): Result<String> = runCatching {
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val bodyJson = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            )
        }
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini HTTP ${resp.code}")
            }
            val parsed = JSONObject(raw)
            val text = parsed
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
                .trim()
            if (text.isBlank()) {
                throw IllegalStateException("Gemini ตอบกลับว่างเปล่า")
            }
            text
        }
    }
}
