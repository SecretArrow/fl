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
 * Faucet cooldown watch (periodic 24h, matching the 86400s faucet window):
 * posts the "faucet ready" notification when faucet reminders are enabled.
 */
@HiltWorker
class FaucetCooldownWorker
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
            notifier.postFaucetReady(prefs.faucetReminderEnabled)
            return Result.success()
        }

        companion object {
            const val UNIQUE_NAME = "faucet_cooldown"
        }
    }
