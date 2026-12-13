package com.carhub.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.carhub.app.MainActivity
import com.carhub.app.domain.ScheduleForecast
import java.time.LocalDate
import kotlin.math.abs

/**
 * Posts throttled local Android notifications (at most once per schedule per day) when any
 * active PM / TAX_INSURANCE / CARE_CLEANING recurrence schedule is due soon (<= 1,000 km or <= 30 days)
 * or overdue.
 */
object MaintenanceAlertNotifier {
    const val CHANNEL_ID = "carhub_pm_alerts"
    private const val THROTTLE_PREFS = "carhub_pm_alert_throttle"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "แจ้งเตือนซ่อมบำรุงตามระยะ (PM)",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = "แจ้งเตือนเมื่อระยะเลขไมล์ (ODO) หรือระยะเวลาถึงรอบบำรุงรักษาอย่างใดถึงก่อน"
                    }
                )
            }
        }
    }

    fun checkAndNotify(
        context: Context,
        forecasts: List<ScheduleForecast>,
        vehicleName: String,
        todayIso: String = LocalDate.now().toString(),
    ): Int {
        if (forecasts.isEmpty()) return 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return 0
        }

        val urgent = forecasts.filter { it.isOverdue || it.isDueSoon }
        if (urgent.isEmpty()) return 0

        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(THROTTLE_PREFS, Context.MODE_PRIVATE)
        val unnotified = urgent.filter { fc ->
            !prefs.getBoolean("notified_${fc.schedule.id}_$todayIso", false)
        }
        if (unnotified.isEmpty()) return 0

        ensureChannel(appCtx)
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return 0

        val openIntent = PendingIntent.getActivity(
            appCtx,
            5101,
            Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        var sentCount = 0
        unnotified.take(3).forEach { fc ->
            val sch = fc.schedule
            val itemName = sch.titleTh.ifBlank { sch.title }
            val kmPart = fc.remainingKm?.let { rem ->
                if (rem <= 0.0) "เลย ${abs(rem).toInt()} กม." else "เหลือ ${rem.toInt()} กม."
            }
            val dayPart = fc.remainingDays?.let { d ->
                if (d <= 0L) "เลย ${abs(d)} วัน" else "เหลือ $d วัน"
            }
            val detail = listOfNotNull(kmPart, dayPart).joinToString(" • ").ifBlank { "ถึงรอบบำรุงรักษา" }
            val statusLabel = if (fc.isOverdue) "เลยกำหนดซ่อมบำรุง" else "ใกล้ถึงรอบบำรุงรักษา"

            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("$statusLabel ($vehicleName): $itemName")
                .setContentText("$detail (${sch.category.labelTh})")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$itemName — $detail\nหมวด: ${sch.category.labelTh} • แตะเพื่อเปิด CarHub")
                )
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()

            nm.notify(sch.id.hashCode(), notification)
            prefs.edit().putBoolean("notified_${sch.id}_$todayIso", true).apply()
            sentCount++
        }

        return sentCount
    }
}
