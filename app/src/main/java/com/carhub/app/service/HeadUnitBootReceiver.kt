package com.carhub.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carhub.app.MainActivity
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Automatically opens CarHub / starts a GPS trip when an in-car Android Head Unit boots on ACC ON
 * and the user has enabled Head-Unit auto-tracking (only requires "While using the app" GPS).
 */
class HeadUnitBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        if (!CarHubAutomationPrefs.isAutoTripOnHeadUnitBoot(context)) return

        // Bring CarHub to foreground on ACC/boot so Android 15 "While using the app" GPS
        // can legally initialize without requiring "Allow all the time" background permission.
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON") {
            runCatching {
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(launchIntent)
            }
        }

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val vehicleId = runCatching { DriveTriggerLauncher.resolveDefaultVehicleId(context) }.getOrNull()
                if (!vehicleId.isNullOrBlank()) {
                    DriveTriggerLauncher.startTripForTrigger(
                        context = context,
                        vehicleId = vehicleId,
                        triggerSource = TriggerSource.HEAD_UNIT,
                    )
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}
