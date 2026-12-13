package com.carhub.app.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.HubOutboxEntity
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.remote.CarHubCloudSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Opt-in Android NotificationListenerService that captures Thai highway toll notifications
 * (M-Pass / Krungthai / M-Flow / Easy Pass), records them into TOLLS_OTHER, and queues
 * pending_review items into ANALYTICS_HUB_OUTBOX so Money Expense Hub Inbox decides what to record.
 */
class CarHubTollNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBar = sbn ?: return
        val appCtx = applicationContext
        if (statusBar.packageName == appCtx.packageName) return
        if (!CarHubAutomationPrefs.isAutoCaptureTollNotificationsEnabled(appCtx)) return

        val extras = statusBar.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val contentText = bigText.ifBlank { normalText }

        val parsed = TollNotificationParser.parse(
            packageName = statusBar.packageName.orEmpty(),
            title = title,
            text = contentText,
        ) ?: return

        val dedupePrefs = appCtx.getSharedPreferences(DEDUPE_PREFS, Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val prevMs = dedupePrefs.getLong(parsed.dedupeKey, 0L)
        if (nowMs - prevMs < DEDUPE_WINDOW_MS) {
            return
        }
        dedupePrefs.edit().putLong(parsed.dedupeKey, nowMs).apply()

        scope.launch {
            runCatching {
                val dao = CarHubDatabase.getInstance(appCtx).carHubDao()
                val year = LocalDate.now().year
                val vehicles = dao.getVehiclesByYear(year).ifEmpty {
                    val latestYear = dao.getAvailableYears().maxOrNull() ?: year
                    dao.getVehiclesByYear(latestYear)
                }
                val targetVehicle = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull() ?: return@launch
                val targetYear = targetVehicle.year

                val id = "toll_notif_${UUID.randomUUID().toString().take(8)}"
                val refId = "car_toll_${targetYear}_$id"
                val nowIso = Instant.now().toString()
                val todayIso = LocalDate.now().toString()

                dao.upsertTollOther(
                    TollsOtherEntity(
                        id = id,
                        vehicleId = targetVehicle.id,
                        year = targetYear,
                        category = parsed.category,
                        title = parsed.title,
                        amount = parsed.amount,
                        date = todayIso,
                        odometerKm = targetVehicle.currentOdoKm,
                        linkedTxRefId = refId,
                        note = parsed.note,
                        updatedAt = nowIso,
                    )
                )
                dao.upsertHubOutbox(
                    HubOutboxEntity(
                        externalRefId = refId,
                        sourceApp = "car_hub",
                        sourceYear = targetYear,
                        type = "expense",
                        subCategory = "ค่าเดินทาง",
                        amount = parsed.amount,
                        date = todayIso,
                        title = parsed.title,
                        note = parsed.note,
                        linkedEntityId = id,
                        status = "pending_review",
                        updatedAt = nowIso,
                    )
                )
                CarHubCloudSyncClient.autoPushIfConfigured(appCtx, dao, targetYear)
            }
        }
    }

    companion object {
        private const val DEDUPE_PREFS = "carhub_toll_notif_dedupe"
        private const val DEDUPE_WINDOW_MS = 5 * 60 * 1000L

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, CarHubTollNotificationListener::class.java).flattenToString()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
