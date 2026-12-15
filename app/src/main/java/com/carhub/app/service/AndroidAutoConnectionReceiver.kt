package com.carhub.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.carhub.app.MainActivity
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

object DriveTriggerLauncher {
    private const val FALLBACK_CHANNEL_ID = "carhub_trigger_fallback_channel"
    private const val FALLBACK_NOTIFICATION_ID = 4104

    suspend fun resolveDefaultVehicleId(context: Context): String? {
        val dao = CarHubDatabase.getInstance(context).carHubDao()
        val year = LocalDate.now().year
        val vehicles = dao.getVehiclesByYear(year).ifEmpty {
            dao.getAvailableYears().firstOrNull()?.let { dao.getVehiclesByYear(it) }.orEmpty()
        }
        return (vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull())?.id
    }

    fun startTripForTrigger(
        context: Context,
        vehicleId: String?,
        triggerSource: TriggerSource,
    ): Boolean {
        val appContext = context.applicationContext
        if (!CarTripForegroundService.canStartForegroundTripService(appContext)) {
            postPermissionRequiredNotification(appContext, triggerSource)
            return false
        }
        val serviceIntent = Intent(appContext, CarTripForegroundService::class.java).apply {
            action = CarTripForegroundService.ACTION_START_TRIP
            if (!vehicleId.isNullOrBlank()) {
                putExtra(CarTripForegroundService.EXTRA_VEHICLE_ID, vehicleId)
            }
            putExtra(CarTripForegroundService.EXTRA_TRIGGER_SOURCE, triggerSource.name)
        }
        return runCatching {
            ContextCompat.startForegroundService(appContext, serviceIntent)
            true
        }.getOrElse {
            postTapToStartNotification(appContext, triggerSource)
            false
        }
    }

    fun endTripForTrigger(
        context: Context,
        vehicleId: String?,
        triggerSource: TriggerSource,
        saveParking: Boolean = true,
        forceEnd: Boolean = false,
    ) {
        if (!LiveDriveBus.activeDrive.value.isRecording && !forceEnd) {
            return
        }
        val appContext = context.applicationContext
        val serviceIntent = Intent(appContext, CarTripForegroundService::class.java).apply {
            action = CarTripForegroundService.ACTION_END_TRIP_SAVE_PARKING
            if (!vehicleId.isNullOrBlank()) {
                putExtra(CarTripForegroundService.EXTRA_VEHICLE_ID, vehicleId)
            }
            putExtra(CarTripForegroundService.EXTRA_TRIGGER_SOURCE, triggerSource.name)
            putExtra(CarTripForegroundService.EXTRA_SAVE_PARKING, saveParking)
            putExtra(CarTripForegroundService.EXTRA_FORCE_END, forceEnd)
        }
        runCatching {
            appContext.startService(serviceIntent)
        }
    }

    private fun postTapToStartNotification(context: Context, triggerSource: TriggerSource) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(FALLBACK_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    FALLBACK_CHANNEL_ID,
                    "Android Auto Drive Prompt",
                    NotificationManager.IMPORTANCE_HIGH,
                )
            )
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingAutoSaver.EXTRA_NAV_TAB, "TRIPS_PARKING")
        }
        val pi = PendingIntent.getActivity(
            context,
            205,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sourceLabel = if (triggerSource == TriggerSource.ANDROID_AUTO) "Android Auto" else triggerSource.name
        val notification = NotificationCompat.Builder(context, FALLBACK_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("เชื่อมต่อ $sourceLabel แล้ว")
            .setContentText("แตะเพื่อเปิด CarHub และเริ่มบันทึกทริป")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        manager.notify(FALLBACK_NOTIFICATION_ID, notification)
    }

    private fun postPermissionRequiredNotification(context: Context, triggerSource: TriggerSource) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(FALLBACK_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    FALLBACK_CHANNEL_ID,
                    "Android Auto Drive Prompt",
                    NotificationManager.IMPORTANCE_HIGH,
                )
            )
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ParkingAutoSaver.EXTRA_NAV_TAB, "TRIPS_PARKING")
        }
        val pi = PendingIntent.getActivity(
            context,
            206,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sourceLabel = when (triggerSource) {
            TriggerSource.ANDROID_AUTO -> "Android Auto"
            TriggerSource.HEAD_UNIT -> "จอรถ Android"
            else -> triggerSource.name
        }
        val notification = NotificationCompat.Builder(context, FALLBACK_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("ต้องอนุญาตสิทธิ์ GPS ก่อนจับทริป ($sourceLabel)")
            .setContentText("แตะเพื่อเปิด CarHub แล้วกดอนุญาตสิทธิ์ตำแหน่ง")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        manager.notify(FALLBACK_NOTIFICATION_ID, notification)
    }
}

class AndroidAutoConnectionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_ENTER_CAR_MODE_PRIORITIZED = "android.app.action.ENTER_CAR_MODE_PRIORITIZED"
        const val ACTION_EXIT_CAR_MODE_PRIORITIZED = "android.app.action.EXIT_CAR_MODE_PRIORITIZED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val status: AndroidAutoStatus? = when (action) {
            UiModeManager.ACTION_ENTER_CAR_MODE,
            ACTION_ENTER_CAR_MODE_PRIORITIZED -> AndroidAutoStatus.PROJECTION

            UiModeManager.ACTION_EXIT_CAR_MODE,
            ACTION_EXIT_CAR_MODE_PRIORITIZED -> AndroidAutoStatus.NOT_CONNECTED

            CarConnection.ACTION_CAR_CONNECTION_UPDATED -> {
                val stateExtra = intent.getIntExtra(CarConnection.CAR_CONNECTION_STATE, -1)
                when (stateExtra) {
                    CarConnection.CONNECTION_TYPE_PROJECTION -> AndroidAutoStatus.PROJECTION
                    CarConnection.CONNECTION_TYPE_NATIVE -> AndroidAutoStatus.NATIVE
                    CarConnection.CONNECTION_TYPE_NOT_CONNECTED -> AndroidAutoStatus.NOT_CONNECTED
                    else -> {
                        val uiModeMgr = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
                        if (uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_CAR) {
                            AndroidAutoStatus.PROJECTION
                        } else {
                            AndroidAutoStatus.NOT_CONNECTED
                        }
                    }
                }
            }

            else -> null
        }

        if (status == null) return
        LiveDriveBus.androidAutoStatus.value = status

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val vehicleId = runCatching { DriveTriggerLauncher.resolveDefaultVehicleId(context) }.getOrNull()
                when (status) {
                    AndroidAutoStatus.PROJECTION,
                    AndroidAutoStatus.NATIVE -> {
                        if (!vehicleId.isNullOrBlank() && CarHubAutomationPrefs.isAutoTripOnAndroidAuto(context)) {
                            DriveTriggerLauncher.startTripForTrigger(
                                context = context,
                                vehicleId = vehicleId,
                                triggerSource = TriggerSource.ANDROID_AUTO,
                            )
                        }
                    }

                    AndroidAutoStatus.NOT_CONNECTED -> {
                        DriveTriggerLauncher.endTripForTrigger(
                            context = context,
                            vehicleId = vehicleId,
                            triggerSource = TriggerSource.ANDROID_AUTO,
                            saveParking = CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(context),
                        )
                    }
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}
