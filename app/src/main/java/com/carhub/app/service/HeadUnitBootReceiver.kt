package com.carhub.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carhub.app.data.model.TriggerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Automatically starts a GPS trip when an in-car Android Head Unit boots on ACC ON
 * and the user has enabled Head-Unit boot auto-tracking.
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
