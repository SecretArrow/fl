package com.secretarrow.fl.feature.wallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.WalletAccount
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State machine for the faucet claim flow (inline banners, never dialogs). */
sealed interface ClaimUi {
    data object Idle : ClaimUi

    data object Claiming : ClaimUi

    data class NeedsWeb(
        val url: String,
        val message: String,
    ) : ClaimUi

    data class Granted(
        val amountFlop: String,
    ) : ClaimUi

    data class Failed(
        val message: String,
    ) : ClaimUi
}

/** Wallet tab UI state (Loading / Content / Error with retry). */
sealed interface WalletUiState {
    data object Loading : WalletUiState

    data class Content(
        val accounts: List<WalletAccount>,
        val activeAccountId: String?,
        val faucet: FaucetStatus?,
        val faucetSummary: String,
        val claim: ClaimUi,
        val refreshing: Boolean,
        val offline: Boolean,
    ) : WalletUiState

    data class Error(
        val message: String,
    ) : WalletUiState
}

/**
 * Wallet tab: account list, the active account, live faucet status and the
 * faucet claim flow. Claims that must be finished on the web surface a
 * [ClaimUi.NeedsWeb] state whose URL the screen opens via Nav.openExternal.
 */
@HiltViewModel
class WalletViewModel
    @Inject
    constructor(
        private val walletRepo: WalletRepository,
        private val bridge: FlCoreBridge,
    ) : ViewModel() {
        private data class Live(
            val claim: ClaimUi = ClaimUi.Idle,
            val refreshing: Boolean = true,
            val offline: Boolean = false,
            val faucet: FaucetStatus? = null,
        )

        private val live = MutableStateFlow(Live())
        private val retryTick = MutableStateFlow(0)

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<WalletUiState> =
            retryTick
                .flatMapLatest<Int, WalletUiState> {
                    combine(
                        walletRepo.accounts,
                        walletRepo.activeAccount,
                        live,
                    ) { accounts, active, liveState ->
                        WalletUiState.Content(
                            accounts = accounts,
                            activeAccountId = active?.id,
                            faucet = liveState.faucet,
                            faucetSummary = liveState.faucet?.let(::describeFaucet).orEmpty(),
                            claim = liveState.claim,
                            refreshing = liveState.refreshing,
                            offline = liveState.offline,
                        )
                    }
                }.catch { emit(WalletUiState.Error("Could not load your wallets. ${it.message ?: ""}".trim())) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WalletUiState.Loading)

        init {
            refresh()
        }

        /** Reloads the faucet status and every account balance (async, inline). */
        fun refresh() {
            retryTick.value = retryTick.value + 1
            live.update { it.copy(refreshing = true) }
            viewModelScope.launch {
                var offline = false
                walletRepo.accounts.first().forEach { account ->
                    runCatching { walletRepo.refreshBalance(account.id) }.onFailure { offline = true }
                }
                val faucet = runCatching { bridge.faucetStatus() }.getOrNull()
                if (faucet == null) offline = true
                live.update {
                    it.copy(
                        refreshing = false,
                        offline = offline,
                        faucet = faucet ?: it.faucet,
                    )
                }
            }
        }

        /** Claims from the faucet for the active account; safe to call repeatedly. */
        fun faucetClaim() {
            viewModelScope.launch {
                val active = walletRepo.activeAccount.firstOrNull()
                if (active == null) {
                    live.update { it.copy(claim = ClaimUi.Failed("Create or import a wallet before claiming from the faucet.")) }
                    return@launch
                }
                live.update { it.copy(claim = ClaimUi.Claiming) }
                runCatching { bridge.faucetClaim(active.address) }
                    .onSuccess { result ->
                        when {
                            result.granted -> {
                                runCatching { walletRepo.refreshBalance(active.id) }
                                live.update { it.copy(claim = ClaimUi.Granted(result.amountFlop ?: "")) }
                            }
                            result.requiresWeb ->
                                live.update {
                                    it.copy(
                                        claim =
                                            ClaimUi.NeedsWeb(
                                                url = result.url,
                                                message =
                                                    result.message.ifBlank {
                                                        "This claim needs to be completed in the web faucet."
                                                    },
                                            ),
                                    )
                                }
                            else ->
                                live.update {
                                    it.copy(
                                        claim =
                                            ClaimUi.Failed(
                                                result.message.ifBlank { "The faucet is not available for this wallet right now." },
                                            ),
                                    )
                                }
                        }
                    }.onFailure {
                        live.update { it.copy(claim = ClaimUi.Failed("Faucet unreachable — check your connection and try again.")) }
                    }
            }
        }

        /** Clears the current claim banner. */
        fun dismissClaim() {
            live.update { it.copy(claim = ClaimUi.Idle) }
        }

        /** Marks the account with [id] as the active one. */
        fun setActive(id: String) {
            viewModelScope.launch { walletRepo.setActive(id) }
        }

        private fun describeFaucet(faucet: FaucetStatus): String {
            val minSpend = Formatters.formatFlop(faucet.minimumRefillSpendFlop)
            val refill = Formatters.formatFlop(faucet.refillFlop)
            val cap = Formatters.formatFlop(faucet.rolling24hCapFlop)
            return "Spend $minSpend FLOP on real inference to unlock $refill FLOP refills, " +
                "capped at $cap FLOP per 24 hours."
        }
    }
