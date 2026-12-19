package com.watermelon.app.updater

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watermelon.app.BuildConfig
import java.util.concurrent.TimeUnit

/** Checks for a new release twice a day so users hear about updates even with the app closed. */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)?.let { UpdateNotifier.notifyOnce(applicationContext, it) }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork("update_check", ExistingPeriodicWorkPolicy.KEEP, request)
            }
        }
    }
}
