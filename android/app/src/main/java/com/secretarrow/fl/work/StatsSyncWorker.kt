package com.secretarrow.fl.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.data.repo.StatsRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.notifications.Notifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException

/**
 * Periodic network stats sync (every 12h, network required): refreshes the
 * latest stats into the repository cache. [Result.retry] on IO failures.
 */
@HiltWorker
class StatsSyncWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        walletRepo: WalletRepository,
        private val statsRepo: StatsRepository,
        private val notifier: Notifier,
        private val settingsRepo: SettingsRepository,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result =
            try {
                statsRepo.refresh()
                maybePostSnapshotAlert(settingsRepo, notifier)
                Result.success()
            } catch (e: IOException) {
                Result.retry()
            } catch (e: Exception) {
                Result.failure()
            }

        companion object {
            const val UNIQUE_NAME = "stats_sync"
        }
    }
