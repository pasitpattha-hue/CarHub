package com.carhub.app.data.remote

import android.content.Context
import android.os.Build
import com.carhub.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Google AI Studio (Gemini API) integration for CarHub Android:
 * - Resolves API key from user preferences first, then local `.env`-injected BuildConfig.GEMINI_API_KEY.
 * - Uses `gemini-2.5-flash` with automatic fallback to `gemini-2.5-flash-lite`.
 * - Analyzes OBD-II DTC fault codes, symptoms, and upcoming maintenance TCO in plain Thai.
 */
object CarHubGeminiService {
    private const val PREFS_NAME = "carhub_gemini_prefs"
    private const val KEY_RUNTIME_API_KEY = "gemini_api_key"
    private const val PRIMARY_MODEL = "gemini-2.5-flash"
    private const val FALLBACK_MODEL = "gemini-2.5-flash-lite"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun getConfiguredApiKey(context: Context): String {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return ""
        }
        val prefsKey = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RUNTIME_API_KEY, "")
            .orEmpty()
            .trim()
        if (prefsKey.isNotBlank() && prefsKey != "MY_GEMINI_API_KEY") {
            return prefsKey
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

    private fun callGenerateContent(
        apiKey: String,
        model: String,
        prompt: String,
    ): Result<String> = runCatching {
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val bodyJson = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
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
