package com.carhub.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.carhub.app.MainActivity
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.domain.ParkingSaveDecision
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

object ParkingAutoSaver {
    const val CHANNEL_ID = "carhub_parking_channel"
    const val NOTIFICATION_ID = 4102
    const val KEY_PILLAR_INPUT = "key_pillar_input"

    const val EXTRA_NAV_TAB = "extra_nav_tab"
    const val EXTRA_PARKING_ACTION = "extra_parking_action"
    const val EXTRA_PARKING_ID = "extra_parking_id"
    const val ACTION_UPDATE_PILLAR = "com.carhub.app.ACTION_UPDATE_PILLAR"
    const val ACTION_START_TIMER = "com.carhub.app.ACTION_START_TIMER"
    const val ACTION_TAKE_PHOTO = "com.carhub.app.ACTION_TAKE_PHOTO"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Parking Spot & Timer",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Auto-saved parking location, pillar notes, and parking timer alerts"
            }
            manager.createNotificationChannel(channel)
        }
    }

    suspend fun saveSpotAndNotify(
        context: Context,
        vehicleId: String,
        lat: Double,
        lng: Double,
        triggerSource: TriggerSource = TriggerSource.BT_STEREO,
    ): ParkingSaveDecision {
        val db = CarHubDatabase.getInstance(context)
        val dao = db.carHubDao()
        val geofences = dao.getActiveGeofences()
        val year = LocalDate.now().year
        val nowIso = Instant.now().toString()
        val id = "park_${UUID.randomUUID().toString().take(8)}"

        val decision = ParkingAndGeofenceEngine.evaluateAutoSaveParking(
            id = id,
            vehicleId = vehicleId,
            year = year,
            lat = lat,
            lng = lng,
            geofences = geofences,
            triggerSource = triggerSource,
            savedAtIso = nowIso,
        )

        if (decision.shouldNotifyUser) {
            dao.deactivateAllParkingSpots()
            dao.upsertParkingLog(decision.parkingLog)
            postRichParkingNotification(context, decision)
        } else {
            // Still record suppressed parking entry with isActive=false for audit trail
            dao.upsertParkingLog(decision.parkingLog)
        }
        return decision
    }

    fun postRichParkingNotification(context: Context, decision: ParkingSaveDecision) {
        ensureChannel(context)
        val log = decision.parkingLog

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NAV_TAB, "TRIPS_PARKING")
            putExtra(EXTRA_PARKING_ID, log.id)
        }
        val contentPi = PendingIntent.getActivity(
            context, 100, openAppIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 1. Enter Floor / Pillar inline RemoteInput action
        val remoteInput = RemoteInput.Builder(KEY_PILLAR_INPUT)
            .setLabel("Floor / Zone / Pillar (e.g. B2 D04)")
            .build()
        val pillarIntent = Intent(context, CarHubNotificationActionReceiver::class.java).apply {
            action = ACTION_UPDATE_PILLAR
            putExtra(EXTRA_PARKING_ID, log.id)
        }
        val pillarPi = PendingIntent.getBroadcast(
            context, 101, pillarIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val pillarAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit,
            "Enter Floor/Pillar",
            pillarPi,
        ).addRemoteInput(remoteInput).build()

        // 2. Take Pillar Photo action
        val photoIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NAV_TAB, "TRIPS_PARKING")
            putExtra(EXTRA_PARKING_ACTION, ACTION_TAKE_PHOTO)
            putExtra(EXTRA_PARKING_ID, log.id)
        }
        val photoPi = PendingIntent.getActivity(
            context, 102, photoIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 3. Start Parking Timer action (2 hours default)
        val timerIntent = Intent(context, CarHubNotificationActionReceiver::class.java).apply {
            action = ACTION_START_TIMER
            putExtra(EXTRA_PARKING_ID, log.id)
        }
        val timerPi = PendingIntent.getBroadcast(
            context, 103, timerIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 4. 1-Tap Google Maps Walking Nav
        val walkIntent = Intent(Intent.ACTION_VIEW, Uri.parse(decision.walkingNavigationUri)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val walkPi = PendingIntent.getActivity(
            context, 104, walkIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Parking Spot Auto-Saved")
            .setContentText("Tap to add Floor/Pillar or navigate back to your car")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Coordinates: ${"%.5f".format(log.lat)}, ${"%.5f".format(log.lng)}\n" +
                        "Source: ${log.triggerSource.name}. Add floor/pillar, snap a pillar photo, or start a parking timer."
                )
            )
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .addAction(pillarAction)
            .addAction(android.R.drawable.ic_menu_camera, "Pillar Photo", photoPi)
            .addAction(android.R.drawable.ic_menu_recent_history, "2h Timer", timerPi)
            .addAction(android.R.drawable.ic_menu_directions, "Walk to Car", walkPi)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }
}
