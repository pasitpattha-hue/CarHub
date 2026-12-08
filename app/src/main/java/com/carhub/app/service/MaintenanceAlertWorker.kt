package com.carhub.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.MaintenanceForecastEngine
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class MaintenanceAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dao = CarHubDatabase.getInstance(applicationContext).carHubDao()
        val year = LocalDate.now().year
        val todayIso = LocalDate.now().toString()
        val vehicles = dao.getVehiclesByYear(year)
        val schedules = dao.getSchedulesByYear(year)
        val maintLogs = dao.getMaintenanceLogsByYear(year)
        val trips = dao.getTripsByYear(year)

        val urgentSummaries = mutableListOf<String>()
        vehicles.forEach { vehicle ->
            val pendingKm = trips.filter { it.vehicleId == vehicle.id && !it.isReconciled }.sumOf { it.adjustedOdoKm }
            val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(vehicle.lastConfirmedOdoKm, pendingKm)
            val vSchedules = schedules.filter { it.vehicleId == vehicle.id }
            val due = MaintenanceForecastEngine.evaluateSchedules(vSchedules, maintLogs, liveOdo, todayIso)
                .filter { it.isDueSoon || it.isOverdue }

            due.take(3).forEach { f ->
                val kmText = f.remainingKm?.let { "${it.toInt()} km" } ?: "-"
                val daysText = f.remainingDays?.let { "${it}d" } ?: "-"
                urgentSummaries.add("${vehicle.name}: ${f.schedule.title} ($kmText / $daysText, est. ฿${formatMoney2Dec(f.estimatedCost)})")
            }
        }

        if (urgentSummaries.isNotEmpty()) {
            postReminderNotification(urgentSummaries)
        }
        return Result.success()
    }

    private fun postReminderNotification(lines: List<String>) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Maintenance & Renewal Reminders", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val body = lines.joinToString("\n")
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("${lines.size} Vehicle Maintenance / Renewal Alert(s)")
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val WORK_NAME = "carhub_daily_maintenance_alert"
        const val CHANNEL_ID = "carhub_maintenance_channel"
        const val NOTIFICATION_ID = 4103

        fun scheduleDaily(context: Context) {
            val request = PeriodicWorkRequestBuilder<MaintenanceAlertWorker>(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
