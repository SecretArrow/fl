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
import kotlinx.coroutines.flow.first

/**
 * Periodic balance sync (every 6h, network required): refreshes every stored
 * account balance into the DataStore cache. Returns [Result.retry] on IO
 * failures so WorkManager backs off, and failure on unrecoverable errors.
 */
@HiltWorker
class BalanceSyncWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val walletRepo: WalletRepository,
        statsRepo: StatsRepository,
        private val notifier: Notifier,
        private val settingsRepo: SettingsRepository,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            val accounts =
                try {
                    walletRepo.accounts.first()
                } catch (e: IOException) {
                    return Result.retry()
                } catch (e: Exception) {
                    return Result.failure()
                }
            var networkFailure = false
            for (account in accounts) {
                try {
                    walletRepo.refreshBalance(account.id)
                } catch (e: IOException) {
                    networkFailure = true
                } catch (e: Exception) {
                    // A single rejected account must not fail the whole sync.
                }
            }
            maybePostSnapshotAlert(settingsRepo, notifier)
            return if (networkFailure) Result.retry() else Result.success()
        }

        companion object {
            const val UNIQUE_NAME = "balance_sync"
        }
    }
