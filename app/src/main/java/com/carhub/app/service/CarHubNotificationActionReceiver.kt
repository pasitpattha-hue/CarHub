package com.carhub.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.carhub.app.data.local.CarHubDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Handles internal notification actions (`android:exported="false"`) so external apps
 * cannot spoof odometer calibration or parking spot updates via exported Bluetooth broadcasts.
 */
class CarHubNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        when (action) {
            HomeArrivalOdoPrompter.ACTION_SUBMIT_HOME_ODO -> {
                val vehicleId = intent.getStringExtra(HomeArrivalOdoPrompter.EXTRA_VEHICLE_ID) ?: return
                val rawText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(HomeArrivalOdoPrompter.KEY_HOME_ODO_INPUT)
                    ?.toString()
                    ?.replace(",", "")
                    ?.trim()
                val enteredOdo = rawText?.toDoubleOrNull() ?: return
                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val outcome = HomeArrivalOdoPrompter.applyConfirmedHomeOdo(
                            context = context,
                            vehicleId = vehicleId,
                            newConfirmedOdoKm = enteredOdo,
                        )
                        HomeArrivalOdoPrompter.ensureChannel(context)
                        val note = NotificationCompat.Builder(context, HomeArrivalOdoPrompter.CHANNEL_ID)
                            .setSmallIcon(android.R.drawable.ic_menu_compass)
                            .setContentTitle(if (outcome.ok) "อัปเดตเลขไมล์ & ปรับ Ratio สำเร็จ" else "บันทึกเลขไมล์ไม่สำเร็จ")
                            .setContentText(outcome.message)
                            .setAutoCancel(true)
                            .build()
                        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        mgr.notify(HomeArrivalOdoPrompter.NOTIFICATION_ID + 1, note)
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }

            ParkingAutoSaver.ACTION_UPDATE_PILLAR -> {
                val parkingId = intent.getStringExtra(ParkingAutoSaver.EXTRA_PARKING_ID) ?: return
                val inputText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(ParkingAutoSaver.KEY_PILLAR_INPUT)
                    ?.toString()
                    ?.trim()
                    ?: return
                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val spot = dao.getActiveParkingSpot()
                        if (spot != null && spot.id == parkingId) {
                            dao.upsertParkingLog(spot.copy(floorZonePillar = inputText, updatedAt = Instant.now().toString()))
                        }
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }

            ParkingAutoSaver.ACTION_START_TIMER -> {
                val parkingId = intent.getStringExtra(ParkingAutoSaver.EXTRA_PARKING_ID) ?: return
                val pendingResult: PendingResult? = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = CarHubDatabase.getInstance(context).carHubDao()
                        val spot = dao.getActiveParkingSpot()
                        if (spot != null && spot.id == parkingId) {
                            val expiresAt = System.currentTimeMillis() + (120 * 60_000L)
                            dao.upsertParkingLog(
                                spot.copy(
                                    timerMinutes = 120,
                                    timerExpiresAtMs = expiresAt,
                                    updatedAt = Instant.now().toString(),
                                )
                            )
                        }
                    } finally {
                        runCatching { pendingResult?.finish() }
                    }
                }
            }
        }
    }
}
