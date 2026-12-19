package com.watermelon.data.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watermelon.domain.repository.DailyMixRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/** Rebuilds the daily mix each morning, even if the app isn't opened. */
class DailyMixWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun dailyMixRepository(): DailyMixRepository
    }

    override suspend fun doWork(): Result {
        runCatching {
            EntryPointAccessors.fromApplication(applicationContext, Deps::class.java)
                .dailyMixRepository()
                .refreshIfDue()
        }.onFailure { Timber.w(it, "DailyMixWorker failed") }
        // Always succeed: a missed day is retried by the next run or the next app open.
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "daily_mix"
        private val RUN_AT: LocalTime = LocalTime.of(6, 0)

        /** Idempotent; safe to call on every app start. */
        fun schedule(context: Context) {
            runCatching {
                val now = LocalDateTime.now()
                var next = LocalDate.now().atTime(RUN_AT)
                if (!next.isAfter(now)) next = next.plusDays(1)
                val request = PeriodicWorkRequestBuilder<DailyMixWorker>(1, TimeUnit.DAYS)
                    .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Timber.w(it, "Could not schedule DailyMixWorker") }
        }
    }
}
