package com.carhub.app.service

import android.content.Context
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.flow.MutableStateFlow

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
    val startedAtIso: String = "",
    val lastLat: Double? = null,
    val lastLng: Double? = null,
)

sealed interface TriggerEvent {
    data class Start(val trigger: TriggerSource) : TriggerEvent
    data class End(val trigger: TriggerSource, val forceEnd: Boolean = false) : TriggerEvent
}

object CarHubAutomationPrefs {
    private const val PREFS_NAME = "carhub_prefs"
    const val KEY_DEMO_SEEDED = "has_seeded_initial_demo"
    const val KEY_AUTO_TRIP_ON_ANDROID_AUTO = "auto_trip_on_android_auto"
    const val KEY_AUTO_PARKING_ON_ANDROID_AUTO = "auto_parking_on_android_auto"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDemoSeeded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEMO_SEEDED, false)

    fun markDemoSeeded(context: Context) {
        prefs(context).edit().putBoolean(KEY_DEMO_SEEDED, true).apply()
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
}

object LiveDriveBus {
    val activeDrive = MutableStateFlow(ActiveDriveSnapshot())
    val androidAutoStatus = MutableStateFlow(AndroidAutoStatus.NOT_CONNECTED)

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
