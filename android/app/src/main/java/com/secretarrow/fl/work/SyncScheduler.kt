package com.secretarrow.fl.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Central WorkManager scheduling. Every job is unique periodic work, so calling
 * [scheduleAll] repeatedly (e.g. on every app start) never stacks duplicates.
 *
 * - BalanceSyncWorker: every 6h, requires a connection (UPDATE policy);
 * - StatsSyncWorker: every 12h, requires a connection (UPDATE policy);
 * - FaucetCooldownWorker: every 24h (UPDATE policy);
 * - DailyReminderWorker: every 24h with an initial delay to the next reminder
 *   hour. scheduleAll enqueues the default 9:00 slot with KEEP so a time
 *   configured in Settings survives restarts; the settings screen reschedules
 *   through [scheduleDailyReminder] / [cancelDailyReminder] on change.
 */
object SyncScheduler {
    fun scheduleAll(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.enqueueUniquePeriodicWork(
            BalanceSyncWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BalanceSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(connectedConstraint())
                .build(),
        )
        workManager.enqueueUniquePeriodicWork(
            StatsSyncWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<StatsSyncWorker>(12, TimeUnit.HOURS)
                .setConstraints(connectedConstraint())
                .build(),
        )
        workManager.enqueueUniquePeriodicWork(
            FaucetCooldownWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<FaucetCooldownWorker>(24, TimeUnit.HOURS).build(),
        )
        workManager.enqueueUniquePeriodicWork(
            DailyReminderWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            buildDailyReminderRequest(hour = 9, minute = 0),
        )
    }

    /** (Re-)schedules the daily reminder at [hour]:[minute]; cancels it when disabled. */
    fun scheduleDailyReminder(
        context: Context,
        enabled: Boolean,
        hour: Int,
        minute: Int,
    ) {
        if (!enabled) {
            cancelDailyReminder(context)
            return
        }
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            DailyReminderWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            buildDailyReminderRequest(hour, minute),
        )
    }

    fun cancelDailyReminder(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(DailyReminderWorker.UNIQUE_NAME)
    }

    private fun buildDailyReminderRequest(
        hour: Int,
        minute: Int,
    ): PeriodicWorkRequest {
        val now = LocalDateTime.now()
        var nextRun = now.toLocalDate().atTime(hour, minute)
        if (!nextRun.isAfter(now)) nextRun = nextRun.plusDays(1)
        val initialDelayMs = Duration.between(now, nextRun).toMillis().coerceAtLeast(0L)
        return PeriodicWorkRequestBuilder<DailyReminderWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun connectedConstraint(): Constraints =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
}
