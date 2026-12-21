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

enum class HeadUnitDisplayMode(val prefValue: String) {
    AUTO("auto"),
    HEAD_UNIT("head_unit"),
    PHONE("phone");

    companion object {
        fun fromPref(raw: String?): HeadUnitDisplayMode =
            entries.firstOrNull { it.prefValue.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class HeadUnitRailSide(val prefValue: String) {
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun fromPref(raw: String?): HeadUnitRailSide =
            entries.firstOrNull { it.prefValue.equals(raw, ignoreCase = true) } ?: RIGHT
    }
}

data class ActiveDriveSnapshot(
    val isRecording: Boolean = false,
    val vehicleId: String = "",
    val vehicleName: String = "",
    val activeTriggers: Set<TriggerSource> = emptySet(),
    val rawGpsKm: Double = 0.0,
    val estimatedOdoKmDelta: Double = 0.0,
    val odoScaleRatio: Double = 1.0,
    val liveSpeedKmh: Double = 0.0,
    val startedAtIso: String = "",
    val startedAtEpochMs: Long = 0L,
    val lastLat: Double? = null,
    val lastLng: Double? = null,
    val liveHeadingDeg: Float? = null,
    val arrivedHomeGeofenceName: String? = null,
    val baselineOdoKm: Double = 0.0,
    val sessionResetId: Long = 0L,
)

data class ActiveTripCheckpoint(
    val vehicleId: String,
    val vehicleName: String,
    val tripStartIso: String,
    val startedAtEpochMs: Long,
    val rawGpsKm: Double,
    val odoScaleRatio: Double,
    val baselineOdoKm: Double,
    val lastLat: Double?,
    val lastLng: Double?,
    val triggerSource: TriggerSource,
    val updatedAtMs: Long,
) {
    fun toJsonString(): String = JSONObject().apply {
        put("vehicleId", vehicleId)
        put("vehicleName", vehicleName)
        put("tripStartIso", tripStartIso)
        put("startedAtEpochMs", startedAtEpochMs)
        put("rawGpsKm", rawGpsKm)
        put("odoScaleRatio", odoScaleRatio)
        put("baselineOdoKm", baselineOdoKm)
        if (lastLat != null) put("lastLat", lastLat)
        if (lastLng != null) put("lastLng", lastLng)
        put("triggerSource", triggerSource.name)
        put("updatedAtMs", updatedAtMs)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): ActiveTripCheckpoint? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val vid = obj.optString("vehicleId", "")
                if (vid.isBlank()) return null
                val trigName = obj.optString("triggerSource", TriggerSource.HEAD_UNIT.name)
                val trig = runCatching { TriggerSource.valueOf(trigName) }.getOrDefault(TriggerSource.HEAD_UNIT)
                ActiveTripCheckpoint(
                    vehicleId = vid,
                    vehicleName = obj.optString("vehicleName", ""),
                    tripStartIso = obj.optString("tripStartIso", ""),
                    startedAtEpochMs = obj.optLong("startedAtEpochMs", 0L),
                    rawGpsKm = obj.optDouble("rawGpsKm", 0.0),
                    odoScaleRatio = obj.optDouble("odoScaleRatio", 1.0).takeIf { it > 0.0 } ?: 1.0,
                    baselineOdoKm = obj.optDouble("baselineOdoKm", 0.0),
                    lastLat = if (obj.has("lastLat") && !obj.isNull("lastLat")) obj.optDouble("lastLat") else null,
                    lastLng = if (obj.has("lastLng") && !obj.isNull("lastLng")) obj.optDouble("lastLng") else null,
                    triggerSource = trig,
                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                )
            }.getOrNull()
        }
    }
}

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

data class PendingManualVehicleOdo(
    val vehicleId: String,
    val year: Int,
    val previousConfirmedOdoKm: Double,
    val initialOdoKm: Double,
    val currentOdoKm: Double,
    val lastConfirmedOdoKm: Double,
    val editedAtIso: String,
    val editedAtEpochMs: Long,
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("vehicleId", vehicleId)
        put("year", year)
        put("previousConfirmedOdoKm", previousConfirmedOdoKm)
        put("initialOdoKm", initialOdoKm)
        put("currentOdoKm", currentOdoKm)
        put("lastConfirmedOdoKm", lastConfirmedOdoKm)
        put("editedAtIso", editedAtIso)
        put("editedAtEpochMs", editedAtEpochMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): PendingManualVehicleOdo? {
            if (obj == null) return null
            val vid = obj.optString("vehicleId", "").trim()
            if (vid.isBlank()) return null
            return PendingManualVehicleOdo(
                vehicleId = vid,
                year = obj.optInt("year", 2026),
                previousConfirmedOdoKm = obj.optDouble("previousConfirmedOdoKm", 0.0),
                initialOdoKm = obj.optDouble("initialOdoKm", 0.0),
                currentOdoKm = obj.optDouble("currentOdoKm", 0.0),
                lastConfirmedOdoKm = obj.optDouble("lastConfirmedOdoKm", 0.0),
                editedAtIso = obj.optString("editedAtIso", ""),
                editedAtEpochMs = obj.optLong("editedAtEpochMs", 0L),
            )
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
    const val KEY_HEAD_UNIT_DISPLAY_MODE = "head_unit_display_mode"
    const val KEY_HEAD_UNIT_RAIL_SIDE = "head_unit_rail_side"
    const val KEY_AVOID_RIGHT_EDGE_OVERLAYS = "head_unit_avoid_right_overlays"
    const val KEY_KEEP_SCREEN_ON_IN_CAR = "head_unit_keep_screen_on"
    const val KEY_AUTO_TRIP_ON_HEAD_UNIT_BOOT = "head_unit_auto_trip_boot"
    const val KEY_ACTIVE_TRIP_CHECKPOINT_JSON = "active_trip_checkpoint_json"
    const val KEY_PENDING_MANUAL_ODOS_JSON = "pending_manual_vehicle_odos_json"
    const val KEY_AUTO_CAPTURE_TOLL_NOTIFICATIONS = "auto_capture_toll_notifications"
    const val KEY_DELETED_ENTITY_IDS = "deleted_entity_ids"
    const val KEY_LAST_SYNCED_ENTITY_IDS = "last_synced_entity_ids"
    const val KEY_DVR_FOLDER_TREE_URI = "dvr_folder_tree_uri"
    const val KEY_HEAD_UNIT_LAN_HOST = "head_unit_lan_host"
    const val KEY_WITNESS_DEVICE_NODE_ID = "witness_device_node_id"

    // Google Sign-In (Gmail OAuth + Google Drive/Sheets direct sync)
    const val KEY_GOOGLE_SIGNED_IN = "google_auth_signed_in"
    const val KEY_GOOGLE_ACCOUNT_EMAIL = "google_auth_email"
    const val KEY_GOOGLE_ACCOUNT_NAME = "google_auth_name"
    const val KEY_GOOGLE_ACCESS_TOKEN = "google_auth_access_token"
    const val KEY_GOOGLE_TOKEN_EXPIRES_AT = "google_auth_token_expires_at"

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

    fun getHeadUnitDisplayMode(context: Context): HeadUnitDisplayMode =
        HeadUnitDisplayMode.fromPref(prefs(context).getString(KEY_HEAD_UNIT_DISPLAY_MODE, null))

    fun setHeadUnitDisplayMode(context: Context, mode: HeadUnitDisplayMode) {
        prefs(context).edit().putString(KEY_HEAD_UNIT_DISPLAY_MODE, mode.prefValue).apply()
    }

    fun getHeadUnitRailSide(context: Context): HeadUnitRailSide =
        HeadUnitRailSide.fromPref(prefs(context).getString(KEY_HEAD_UNIT_RAIL_SIDE, null))

    fun setHeadUnitRailSide(context: Context, side: HeadUnitRailSide) {
        prefs(context).edit().putString(KEY_HEAD_UNIT_RAIL_SIDE, side.prefValue).apply()
    }

    fun isAvoidRightEdgeOverlays(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AVOID_RIGHT_EDGE_OVERLAYS, true)

    fun setAvoidRightEdgeOverlays(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AVOID_RIGHT_EDGE_OVERLAYS, enabled).apply()
    }

    fun isKeepScreenOnInCar(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_SCREEN_ON_IN_CAR, true)

    fun setKeepScreenOnInCar(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_SCREEN_ON_IN_CAR, enabled).apply()
    }

    fun isAutoTripOnHeadUnitBoot(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_TRIP_ON_HEAD_UNIT_BOOT, true)

    fun setAutoTripOnHeadUnitBoot(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_TRIP_ON_HEAD_UNIT_BOOT, enabled).apply()
    }

    fun isAutoCaptureTollNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CAPTURE_TOLL_NOTIFICATIONS, false)

    fun setAutoCaptureTollNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CAPTURE_TOLL_NOTIFICATIONS, enabled).apply()
    }

    fun getDeletedEntityIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_DELETED_ENTITY_IDS, emptySet()).orEmpty().toSet()

    fun addDeletedEntityIds(context: Context, ids: Collection<String>) {
        val clean = ids.filter { it.isNotBlank() }
        if (clean.isEmpty()) return
        val next = (getDeletedEntityIds(context) + clean).take(500).toSet()
        prefs(context).edit().putStringSet(KEY_DELETED_ENTITY_IDS, next).apply()
    }

    fun removeDeletedEntityId(context: Context, id: String) {
        if (id.isBlank()) return
        val current = getDeletedEntityIds(context)
        if (id !in current) return
        prefs(context).edit().putStringSet(KEY_DELETED_ENTITY_IDS, current - id).apply()
    }

    private const val KEY_DISMISSED_PLACE_CANDIDATES = "dismissed_place_candidates"

    fun getDismissedPlaceCandidateKeys(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_DISMISSED_PLACE_CANDIDATES, emptySet())?.toSet().orEmpty()

    fun addDismissedPlaceCandidateKey(context: Context, key: String) {
        if (key.isBlank()) return
        val next = (getDismissedPlaceCandidateKeys(context) + key).take(300).toSet()
        prefs(context).edit().putStringSet(KEY_DISMISSED_PLACE_CANDIDATES, next).apply()
    }

    fun getLastSyncedEntityIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_LAST_SYNCED_ENTITY_IDS, emptySet()).orEmpty().toSet()

    fun setLastSyncedEntityIds(context: Context, ids: Set<String>) {
        prefs(context).edit().putStringSet(KEY_LAST_SYNCED_ENTITY_IDS, ids.toSet()).apply()
    }

    fun getDvrFolderTreeUri(context: Context): String =
        prefs(context).getString(KEY_DVR_FOLDER_TREE_URI, "").orEmpty()

    fun setDvrFolderTreeUri(context: Context, uriString: String) {
        prefs(context).edit().putString(KEY_DVR_FOLDER_TREE_URI, uriString.trim()).apply()
    }

    fun getHeadUnitLanHost(context: Context): String =
        prefs(context).getString(KEY_HEAD_UNIT_LAN_HOST, "").orEmpty()

    fun setHeadUnitLanHost(context: Context, host: String) {
        prefs(context).edit().putString(KEY_HEAD_UNIT_LAN_HOST, host.trim()).apply()
    }

    fun getOrCreateWitnessDeviceNodeId(context: Context): String {
        val existing = prefs(context).getString(KEY_WITNESS_DEVICE_NODE_ID, "").orEmpty().trim()
        if (existing.isNotBlank()) return existing
        val created = "node_${java.util.UUID.randomUUID().toString().replace("-", "").take(10)}"
        prefs(context).edit().putString(KEY_WITNESS_DEVICE_NODE_ID, created).apply()
        return created
    }

    fun getActiveTripCheckpoint(context: Context): ActiveTripCheckpoint? =
        ActiveTripCheckpoint.fromJsonString(prefs(context).getString(KEY_ACTIVE_TRIP_CHECKPOINT_JSON, null))

    fun setActiveTripCheckpoint(context: Context, checkpoint: ActiveTripCheckpoint?) {
        if (checkpoint == null) {
            prefs(context).edit().remove(KEY_ACTIVE_TRIP_CHECKPOINT_JSON).commit()
        } else {
            prefs(context).edit().putString(KEY_ACTIVE_TRIP_CHECKPOINT_JSON, checkpoint.toJsonString()).apply()
        }
    }

    fun getPendingManualOdos(context: Context): Map<String, PendingManualVehicleOdo> {
        val raw = prefs(context).getString(KEY_PENDING_MANUAL_ODOS_JSON, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, PendingManualVehicleOdo>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val parsed = PendingManualVehicleOdo.fromJsonObject(root.optJSONObject(key))
                if (parsed != null) {
                    result[key] = parsed
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun savePendingManualOdo(context: Context, entry: PendingManualVehicleOdo) {
        val current = getPendingManualOdos(context).toMutableMap()
        current[entry.vehicleId] = entry
        val root = JSONObject().apply {
            current.forEach { (k, v) -> put(k, v.toJsonObject()) }
        }
        prefs(context).edit().putString(KEY_PENDING_MANUAL_ODOS_JSON, root.toString()).commit()
    }

    fun clearPendingManualOdo(context: Context, vehicleId: String) {
        if (vehicleId.isBlank()) return
        clearPendingManualOdos(context, listOf(vehicleId))
    }

    fun clearPendingManualOdos(context: Context, vehicleIds: Collection<String>) {
        if (vehicleIds.isEmpty()) return
        val current = getPendingManualOdos(context).toMutableMap()
        var changed = false
        vehicleIds.forEach { vid ->
            if (current.remove(vid) != null) changed = true
        }
        if (!changed) return
        val editor = prefs(context).edit()
        if (current.isEmpty()) {
            editor.remove(KEY_PENDING_MANUAL_ODOS_JSON).commit()
        } else {
            val root = JSONObject().apply {
                current.forEach { (k, v) -> put(k, v.toJsonObject()) }
            }
            editor.putString(KEY_PENDING_MANUAL_ODOS_JSON, root.toString()).commit()
        }
    }

    fun isGoogleSignedIn(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GOOGLE_SIGNED_IN, false)

    fun getGoogleAccountEmail(context: Context): String =
        prefs(context).getString(KEY_GOOGLE_ACCOUNT_EMAIL, "").orEmpty()

    fun getGoogleAccountName(context: Context): String =
        prefs(context).getString(KEY_GOOGLE_ACCOUNT_NAME, "").orEmpty()

    fun getGoogleAccessToken(context: Context): String =
        prefs(context).getString(KEY_GOOGLE_ACCESS_TOKEN, "").orEmpty()

    fun getGoogleTokenExpiresAt(context: Context): Long =
        prefs(context).getLong(KEY_GOOGLE_TOKEN_EXPIRES_AT, 0L)

    fun saveGoogleAuth(
        context: Context,
        email: String,
        name: String,
        accessToken: String,
        expiresAtEpochMs: Long,
    ) {
        prefs(context).edit()
            .putBoolean(KEY_GOOGLE_SIGNED_IN, true)
            .putString(KEY_GOOGLE_ACCOUNT_EMAIL, email.trim())
            .putString(KEY_GOOGLE_ACCOUNT_NAME, name.trim())
            .putString(KEY_GOOGLE_ACCESS_TOKEN, accessToken.trim())
            .putLong(KEY_GOOGLE_TOKEN_EXPIRES_AT, expiresAtEpochMs)
            .apply()
    }

    fun clearGoogleAuth(context: Context) {
        prefs(context).edit()
            .remove(KEY_GOOGLE_SIGNED_IN)
            .remove(KEY_GOOGLE_ACCOUNT_EMAIL)
            .remove(KEY_GOOGLE_ACCOUNT_NAME)
            .remove(KEY_GOOGLE_ACCESS_TOKEN)
            .remove(KEY_GOOGLE_TOKEN_EXPIRES_AT)
            .apply()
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
            startedAtEpochMs = System.currentTimeMillis(),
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

    /**
     * Resolves an active trip end trigger with live Bluetooth fallback:
     * if Android Auto (or another trigger) disconnects while the car's Bluetooth stereo/handsfree
     * is still connected and [allowBluetoothFallback] is enabled, keep tracking under [TriggerSource.BT_STEREO].
     */
    fun resolveEndWithBluetoothFallback(
        current: Set<TriggerSource>,
        event: TriggerEvent.End,
        isBluetoothStillConnected: Boolean,
        allowBluetoothFallback: Boolean,
    ): Pair<Set<TriggerSource>, Boolean> {
        if (event.forceEnd) {
            return emptySet<TriggerSource>() to true
        }
        val remaining = current - event.trigger
        return if (remaining.isEmpty() && allowBluetoothFallback && isBluetoothStillConnected && event.trigger != TriggerSource.BT_STEREO) {
            setOf(TriggerSource.BT_STEREO) to false
        } else {
            remaining to remaining.isEmpty()
        }
    }
}
