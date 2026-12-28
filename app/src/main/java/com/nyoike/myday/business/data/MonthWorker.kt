package com.nyoike.myday.business.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nyoike.myday.MyDayApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Retryable offline catch-up for missed business months. WorkManager chooses the
 * execution time. Each run uses the current business zone and the same snapshot
 * comparison as the foreground path. No worker ever closes or removes records.
 * @param context Application supplied by WorkManager.
 * @param parameters Scheduler metadata, deliberately carrying no journal data.
 */
class MonthWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    /** Reschedules a transient storage or publication conflict and propagates scheduler cancellation. */
    override suspend fun doWork(): Result {
        val app = applicationContext as MyDayApplication
        if (!app.backgroundReports) return Result.success()
        return try {
            app.business.consolidate()
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** Registers a single daily catch-up job. Repeated launches leave the existing schedule intact. */
internal fun scheduleMonthReports(context: Context) {
    val work = PeriodicWorkRequestBuilder<MonthWorker>(1, TimeUnit.DAYS).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "monthly-business-reports", ExistingPeriodicWorkPolicy.KEEP, work,
    )
}
