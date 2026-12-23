package com.watermelon.data.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watermelon.domain.repository.FriendRequestRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Every 15 minutes (Android's shortest), even with the app closed: checks for new Blend/collab
 * requests and friend notices. The refresh posts notifications for new ones (FriendNotifier).
 */
class FriendCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun friendRequests(): FriendRequestRepository
    }

    override suspend fun doWork(): Result {
        EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)
            .friendRequests().refresh()
            .onFailure { Timber.w(it, "FriendCheckWorker failed") }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "friend_check"

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<FriendCheckWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Timber.w(it, "Could not schedule FriendCheckWorker") }
        }
    }
}
