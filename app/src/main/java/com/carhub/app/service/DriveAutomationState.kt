package com.carhub.app.service

import android.content.Context
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

enum class AndroidAutoStatus {
    NOT_CONNECTED,
    PROJECTION,
    NATIVE,
}

data class ActiveDriveSnapshot(
    val isRecording: Boolean = false,
    val vehicleId: String = "",
    val vehicleName: String = "",
    val activeTriggers: Set<TriggerSource> = emptySet(),
    val rawGpsKm: Double = 0.0,
    val estimatedOdoKmDelta: Double = 0.0,
    val odoScaleRatio: Double = 1.0,
    val startedAtIso: String = "",
    val lastLat: Double? = null,
    val lastLng: Double? = null,
    val arrivedHomeGeofenceName: String? = null,
    val baselineOdoKm: Double = 0.0,
    val sessionResetId: Long = 0L,
)

data class PendingHomeOdoPrompt(
    val vehicleId: String,
    val vehicleName: String,
    val homeGeofenceName: String,
    val lastConfirmedOdoKm: Double,
    val estimatedOdoKm: Double,
    val pendingRawGpsKm: Double,
    val currentRatio: Double,
    val detectedAtIso: String,
) {
    fun toJsonString(): String = JSONObject().apply {
        put("vehicleId", vehicleId)
        put("vehicleName", vehicleName)
        put("homeGeofenceName", homeGeofenceName)
        put("lastConfirmedOdoKm", lastConfirmedOdoKm)
        put("estimatedOdoKm", estimatedOdoKm)
        put("pendingRawGpsKm", pendingRawGpsKm)
        put("currentRatio", currentRatio)
        put("detectedAtIso", detectedAtIso)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): PendingHomeOdoPrompt? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val vid = obj.optString("vehicleId", "")
                if (vid.isBlank()) return null
                PendingHomeOdoPrompt(
                    vehicleId = vid,
                    vehicleName = obj.optString("vehicleName", "รถยนต์"),
                    homeGeofenceName = obj.optString("homeGeofenceName", "บ้าน"),
                    lastConfirmedOdoKm = obj.optDouble("lastConfirmedOdoKm", 0.0),
                    estimatedOdoKm = obj.optDouble("estimatedOdoKm", 0.0),
                    pendingRawGpsKm = obj.optDouble("pendingRawGpsKm", 0.0),
                    currentRatio = obj.optDouble("currentRatio", 1.0),
                    detectedAtIso = obj.optString("detectedAtIso", ""),
                )
            }.getOrNull()
        }
    }
}

sealed interface TriggerEvent {
    data class Start(val trigger: TriggerSource) : TriggerEvent
    data class End(val trigger: TriggerSource, val forceEnd: Boolean = false) : TriggerEvent
}

object CarHubAutomationPrefs {
    private const val PREFS_NAME = "carhub_prefs"
    const val KEY_DEMO_SEEDED = "has_seeded_initial_demo"
    const val KEY_AUTO_TRIP_ON_BLUETOOTH = "auto_trip_on_bluetooth"
    const val KEY_AUTO_TRIP_ON_ANDROID_AUTO = "auto_trip_on_android_auto"
    const val KEY_AUTO_PARKING_ON_ANDROID_AUTO = "auto_parking_on_android_auto"
    const val KEY_HOME_ODO_PROMPT_ENABLED = "home_odo_prompt_enabled"
    const val KEY_PENDING_HOME_ODO_JSON = "pending_home_odo_prompt_json"

    // Cloud Sync (Google Sheets + Apps Script Web App)
    const val KEY_SPREADSHEET_ID = "cloud_spreadsheet_id"
    const val KEY_GAS_URL = "cloud_gas_url"
    const val KEY_AUTO_CLOUD_SYNC = "cloud_auto_sync_enabled"
    const val KEY_LAST_CLOUD_SYNC_TIME = "cloud_last_sync_time"
    const val KEY_THEME_MODE = "ui_theme_mode" // "system" | "light" | "dark"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDemoSeeded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEMO_SEEDED, false)

    fun markDemoSeeded(context: Context) {
        prefs(context).edit().putBoolean(KEY_DEMO_SEEDED, true).apply()
    }

    fun isAutoTripOnBluetooth(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_TRIP_ON_BLUETOOTH, true)

    fun setAutoTripOnBluetooth(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_TRIP_ON_BLUETOOTH, enabled).apply()
    }

    fun isAutoTripOnAndroidAuto(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_TRIP_ON_ANDROID_AUTO, true)

    fun setAutoTripOnAndroidAuto(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_TRIP_ON_ANDROID_AUTO, enabled).apply()
    }

    fun isAutoParkingOnAndroidAuto(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_PARKING_ON_ANDROID_AUTO, true)

    fun setAutoParkingOnAndroidAuto(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_PARKING_ON_ANDROID_AUTO, enabled).apply()
    }

    fun isHomeOdoPromptEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HOME_ODO_PROMPT_ENABLED, true)

    fun setHomeOdoPromptEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HOME_ODO_PROMPT_ENABLED, enabled).apply()
    }

    fun getPendingHomeOdoPrompt(context: Context): PendingHomeOdoPrompt? =
        PendingHomeOdoPrompt.fromJsonString(prefs(context).getString(KEY_PENDING_HOME_ODO_JSON, null))

    fun setPendingHomeOdoPrompt(context: Context, prompt: PendingHomeOdoPrompt?) {
        if (prompt == null) {
            prefs(context).edit().remove(KEY_PENDING_HOME_ODO_JSON).apply()
        } else {
            prefs(context).edit().putString(KEY_PENDING_HOME_ODO_JSON, prompt.toJsonString()).apply()
        }
        LiveDriveBus.pendingHomeOdoPrompt.value = prompt
    }

    fun getSpreadsheetId(context: Context): String =
        prefs(context).getString(KEY_SPREADSHEET_ID, "").orEmpty()

    fun setSpreadsheetId(context: Context, spreadsheetId: String) {
        prefs(context).edit().putString(KEY_SPREADSHEET_ID, spreadsheetId.trim()).apply()
    }

    fun getGasUrl(context: Context): String =
        prefs(context).getString(KEY_GAS_URL, "").orEmpty()

    fun setGasUrl(context: Context, gasUrl: String) {
        prefs(context).edit().putString(KEY_GAS_URL, gasUrl.trim()).apply()
    }

    fun isAutoCloudSyncEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CLOUD_SYNC, true)

    fun setAutoCloudSyncEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CLOUD_SYNC, enabled).apply()
    }

    fun getLastCloudSyncTime(context: Context): String =
        prefs(context).getString(KEY_LAST_CLOUD_SYNC_TIME, "").orEmpty()

    fun setLastCloudSyncTime(context: Context, label: String) {
        prefs(context).edit().putString(KEY_LAST_CLOUD_SYNC_TIME, label).apply()
    }

    fun getThemeMode(context: Context): String =
        prefs(context).getString(KEY_THEME_MODE, "system").orEmpty().ifBlank { "system" }

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode).apply()
    }
}

object LiveDriveBus {
    val activeDrive = MutableStateFlow(ActiveDriveSnapshot())
    val androidAutoStatus = MutableStateFlow(AndroidAutoStatus.NOT_CONNECTED)
    val pendingHomeOdoPrompt = MutableStateFlow<PendingHomeOdoPrompt?>(null)

    /**
     * Resets the in-progress drive segment so the distance recorded from now on starts at
     * [actualOdoKm]. Used after a Home-arrival ODO confirmation while the trip is still
     * recording (e.g. Bluetooth still connected) so the segment that was just reconciled is
     * not counted twice when the trip finally ends. Bumping [ActiveDriveSnapshot.sessionResetId]
     * signals the active trip recorder to drop its accumulated raw distance and restart the
     * segment baseline at [actualOdoKm].
     */
    fun resetActiveSessionBaseline(actualOdoKm: Double, nowIso: String) {
        val current = activeDrive.value
        if (!current.isRecording) return
        activeDrive.value = current.copy(
            rawGpsKm = 0.0,
            estimatedOdoKmDelta = 0.0,
            startedAtIso = nowIso,
            baselineOdoKm = actualOdoKm,
            sessionResetId = current.sessionResetId + 1,
        )
    }

    /**
     * Resolves active trigger set transitions when multiple triggers (BT Stereo, Android Auto,
     * OBD-II, or Manual) start/stop in any order.
     *
     * Returns Pair(nextTriggers, shouldFinishTrip).
     */
    fun resolveNextActiveTriggers(
        current: Set<TriggerSource>,
        event: TriggerEvent,
    ): Pair<Set<TriggerSource>, Boolean> {
        return when (event) {
            is TriggerEvent.Start -> (current + event.trigger) to false
            is TriggerEvent.End -> {
                if (event.forceEnd) {
                    emptySet<TriggerSource>() to true
                } else {
                    val remaining = current - event.trigger
                    remaining to remaining.isEmpty()
                }
            }
        }
    }
}
