package com.carhub.app.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.remote.CarHubCloudSyncClient
import java.time.LocalDate

/**
 * Retries bidirectional Cloud Sync when network connectivity returns after an offline edit
 * (e.g., Head Unit edited right before shutting off ignition/Wi-Fi hotspot).
 */
class CarHubCloudSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!CarHubAutomationPrefs.isAutoCloudSyncEnabled(applicationContext)) {
            return Result.success()
        }
        val year = inputData.getInt(KEY_SYNC_YEAR, LocalDate.now().year)
        val db = CarHubDatabase.getInstance(applicationContext)
        val dao = db.carHubDao()
        val outcome = runCatching {
            CarHubCloudSyncClient.syncBidirectional(
                context = applicationContext,
                dao = dao,
                year = year,
            )
        }.getOrNull()

        return if (outcome?.ok == true) {
            db.flushWalCheckpoint()
            Result.success()
        } else if (runAttemptCount < 5) {
            Result.retry()
        } else {
            Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "carhub_pending_cloud_sync"
        const val KEY_SYNC_YEAR = "sync_year"

        fun enqueueOnNetwork(context: Context, year: Int) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val input = Data.Builder()
                    .putInt(KEY_SYNC_YEAR, year)
                    .build()
                val req = OneTimeWorkRequestBuilder<CarHubCloudSyncWorker>()
                    .setConstraints(constraints)
                    .setInputData(input)
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
            }
        }
    }
}
