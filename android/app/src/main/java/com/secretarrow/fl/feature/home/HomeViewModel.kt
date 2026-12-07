package com.secretarrow.fl.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.data.repo.StatsRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.core.util.Formatters
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Home dashboard UI state (Loading / Content / Error with retry). */
sealed interface HomeUiState {
    data object Loading : HomeUiState

    data class Content(
        val account: WalletAccount?,
        val tasksDone: Int,
        val tasksTotal: Int,
        val snapshotDaysLeft: Long,
        val faucet: FaucetStatus?,
        val faucetSummary: String,
        val headBlock: Long?,
        val offline: Boolean,
        val refreshing: Boolean,
        val firstRunDone: Boolean,
    ) : HomeUiState

    data class Error(
        val message: String,
    ) : HomeUiState
}

/**
 * Home dashboard: active account + balance, airdrop task progress, snapshot
 * countdown, faucet summary and the latest network head block. Network data is
 * always loaded defensively (runCatching) — a failing faucet or stats call only
 * marks the content [offline][HomeUiState.Content.offline], never crashes.
 */
@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        private val walletRepo: WalletRepository,
        private val airdropRepo: AirdropRepository,
        private val statsRepo: StatsRepository,
        private val settingsRepo: SettingsRepository,
        private val bridge: FlCoreBridge,
    ) : ViewModel() {
        private data class Live(
            val refreshing: Boolean = true,
            val offline: Boolean = false,
            val faucet: FaucetStatus? = null,
        )

        private val live = MutableStateFlow(Live())
        private val retryTick = MutableStateFlow(0)

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<HomeUiState> =
            retryTick
                .flatMapLatest<Int, HomeUiState> {
                    combine(
                        walletRepo.activeAccount,
                        airdropRepo.taskWithProgress(),
                        statsRepo.cached.onStart { emit(null) },
                        settingsRepo.settings.onStart { emit(AppSettings()) },
                        live,
                    ) { account, tasks, stats, settings, liveState ->
                        HomeUiState.Content(
                            account = account,
                            tasksDone = tasks.count { it.second.done },
                            tasksTotal = tasks.size,
                            snapshotDaysLeft = Formatters.daysUntil(Formatters.snapshotTargetEpochMs),
                            faucet = liveState.faucet,
                            faucetSummary = liveState.faucet?.let(::describeFaucet).orEmpty(),
                            headBlock = stats?.headBlock,
                            offline = liveState.offline,
                            refreshing = liveState.refreshing,
                            firstRunDone = settings.firstRunDone,
                        )
                    }
                }.catch { emit(HomeUiState.Error("Could not load your FL dashboard. ${it.message ?: ""}".trim())) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState.Loading)

        init {
            refresh()
        }

        /**
         * Refreshes the active account balance, the faucet status and the network
         * stats asynchronously. Also serves as the retry action for the Error state:
         * bumping the tick re-collects the underlying flows.
         */
        fun refresh() {
            retryTick.value = retryTick.value + 1
            live.update { it.copy(refreshing = true) }
            viewModelScope.launch {
                var offline = false
                val account = walletRepo.activeAccount.firstOrNull()
                if (account != null) {
                    runCatching { walletRepo.refreshBalance(account.id) }.onFailure { offline = true }
                }
                val faucet = runCatching { bridge.faucetStatus() }.getOrNull()
                if (faucet == null) offline = true
                runCatching { statsRepo.refresh() }.onFailure { offline = true }
                live.update {
                    it.copy(
                        refreshing = false,
                        offline = offline,
                        faucet = faucet ?: it.faucet,
                    )
                }
            }
        }

        private fun describeFaucet(faucet: FaucetStatus): String {
            val minSpend = Formatters.formatFlop(faucet.minimumRefillSpendFlop)
            val refill = Formatters.formatFlop(faucet.refillFlop)
            val cap = Formatters.formatFlop(faucet.rolling24hCapFlop)
            return "Spend $minSpend FLOP on real inference to unlock $refill FLOP refills, " +
                "capped at $cap FLOP per 24 hours."
        }
    }
