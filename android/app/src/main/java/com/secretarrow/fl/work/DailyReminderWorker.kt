package com.secretarrow.fl.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.notifications.Notifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

/**
 * Daily reminder (periodic 24h, initial delay to the next reminder hour).
 * Reads the notification prefs and posts the daily reminder if enabled —
 * the Notifier itself also checks the system permission.
 */
@HiltWorker
class DailyReminderWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val settingsRepo: SettingsRepository,
        private val notifier: Notifier,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            val prefs =
                runCatching { settingsRepo.settings.first().notifications }.getOrNull()
                    ?: return Result.success()
            notifier.postDailyReminder(prefs.dailyReminderEnabled, prefs.reminderHour)
            return Result.success()
        }

        companion object {
            const val UNIQUE_NAME = "daily_reminder"
        }
    }
