package com.watermelon.data.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watermelon.data.listening.ListeningRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.util.concurrent.TimeUnit

/** Every 6 hours: uploads the phone's listening summary to the database (listen_days). */
class ListenUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun listening(): ListeningRepository
        fun library(): com.watermelon.data.cloud.LibrarySync
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)
        deps.listening().upload().onFailure { Timber.w(it, "ListenUploadWorker failed") }
        deps.library().sync()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "listen_upload"

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<ListenUploadWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Timber.w(it, "Could not schedule ListenUploadWorker") }
        }
    }
}
