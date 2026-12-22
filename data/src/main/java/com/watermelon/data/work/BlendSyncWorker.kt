package com.watermelon.data.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watermelon.domain.repository.BlendRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Once a day (on any network): picks up Blends a friend started, removes Blends a friend
 * deleted, and rebuilds this phone's copies that are 7 days old. The mix is built here.
 */
class BlendSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun blendRepository(): BlendRepository
    }

    override suspend fun doWork(): Result {
        val result = EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)
            .blendRepository()
            .sync()
        result.onFailure { Timber.w(it, "BlendSyncWorker failed") }
        // Always succeed: tomorrow's run (or the next app open) tries again.
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "blend_sync"

        /** Idempotent; safe to call on every app start. */
        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<BlendSyncWorker>(1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Timber.w(it, "Could not schedule BlendSyncWorker") }
        }
    }
}
