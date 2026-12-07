package com.secretarrow.fl.feature.wallet

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.data.repo.WalletRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Account detail UI state. NotFound covers both deleted accounts and stale ids. */
sealed interface AccountDetailUiState {
    data object Loading : AccountDetailUiState

    data object NotFound : AccountDetailUiState

    data class Content(
        val account: WalletAccount,
        val isActive: Boolean,
        val seedVisible: Boolean,
        val seed: String?,
        val refreshing: Boolean,
        val confirmDelete: Boolean,
        val error: String?,
    ) : AccountDetailUiState

    data class Error(
        val message: String,
    ) : AccountDetailUiState
}

/**
 * Account detail: balance + QR code, hold-to-reveal seed, delete with inline
 * confirmation.
 *
 * Seed reveal note (documented decision): androidx.biometric's BiometricPrompt
 * requires a FragmentActivity, but MainActivity is a ComponentActivity — so the
 * seed is protected with a hold-to-reveal control plus a warning banner instead
 * of a biometric gate. The decrypted phrase only exists in memory while held.
 */
@HiltViewModel
class AccountDetailViewModel
    @Inject
    constructor(
        private val walletRepo: WalletRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private data class Live(
            val seedVisible: Boolean = false,
            val seed: String? = null,
            val refreshing: Boolean = false,
            val confirmDelete: Boolean = false,
            val error: String? = null,
        )

        private val live = MutableStateFlow(Live())
        private val retryTick = MutableStateFlow(0)

        /** SavedStateHandle is the primary id source; the screen supplies the nav key. */
        private val accountIdFlow = MutableStateFlow(savedStateHandle.get<String>(ACCOUNT_ID_KEY).orEmpty())

        @OptIn(ExperimentalCoroutinesApi::class)
        private val accountFlow: Flow<WalletAccount?> =
            accountIdFlow.flatMapLatest { id ->
                if (id.isEmpty()) {
                    flowOf<WalletAccount?>(null)
                } else {
                    walletRepo.accounts.map { list -> list.firstOrNull { it.id == id } }
                }
            }

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<AccountDetailUiState> =
            retryTick
                .flatMapLatest {
                    combine(accountFlow, walletRepo.activeAccount, live) { account, active, liveState ->
                        if (account == null) {
                            AccountDetailUiState.NotFound
                        } else {
                            AccountDetailUiState.Content(
                                account = account,
                                isActive = active?.id == account.id,
                                seedVisible = liveState.seedVisible,
                                seed = liveState.seed,
                                refreshing = liveState.refreshing,
                                confirmDelete = liveState.confirmDelete,
                                error = liveState.error,
                            )
                        }
                    }
                }.catch { emit(AccountDetailUiState.Error("Could not load this account. ${it.message ?: ""}".trim())) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountDetailUiState.Loading)

        /** The nav key carries the id; the handle may be empty depending on the nav host. */
        fun setAccountId(id: String) {
            if (accountIdFlow.value != id) accountIdFlow.value = id
        }

        /** Re-subscribes the underlying flows (retry action for the Error state). */
        fun retry() {
            retryTick.value = retryTick.value + 1
        }

        fun refreshBalance() {
            val id = accountIdFlow.value
            if (id.isEmpty()) return
            live.update { it.copy(refreshing = true) }
            viewModelScope.launch {
                runCatching { walletRepo.refreshBalance(id) }
                    .onSuccess { live.update { it.copy(refreshing = false, error = null) } }
                    .onFailure {
                        live.update { it.copy(refreshing = false, error = "Balance refresh failed — you may be offline.") }
                    }
            }
        }

        /** Hold-to-reveal: decrypts the phrase while the user keeps holding the card. */
        fun onSeedHoldStarted() {
            val id = accountIdFlow.value
            if (id.isEmpty()) return
            live.update { it.copy(seedVisible = true) }
            viewModelScope.launch {
                runCatching { walletRepo.revealMnemonic(id) }
                    .onSuccess { seed -> live.update { it.copy(seed = seed) } }
                    .onFailure { e ->
                        live.update {
                            it.copy(seedVisible = false, error = "Could not unlock the phrase: ${e.message ?: "unknown error"}.")
                        }
                    }
            }
        }

        /** Clears the decrypted phrase from memory as soon as the hold ends. */
        fun onSeedHoldEnded() {
            live.update { it.copy(seedVisible = false, seed = null) }
        }

        fun setActive() {
            val id = accountIdFlow.value
            if (id.isEmpty()) return
            viewModelScope.launch { walletRepo.setActive(id) }
        }

        fun requestDelete() {
            live.update { it.copy(confirmDelete = true) }
        }

        fun cancelDelete() {
            live.update { it.copy(confirmDelete = false) }
        }

        fun delete() {
            val id = accountIdFlow.value
            if (id.isEmpty()) return
            viewModelScope.launch {
                runCatching { walletRepo.delete(id) }
                    .onFailure { e ->
                        live.update {
                            it.copy(confirmDelete = false, error = "Could not delete this account: ${e.message ?: "unknown error"}.")
                        }
                    }
                // On success the accounts flow emits without this account -> NotFound state.
            }
        }

        companion object {
            const val ACCOUNT_ID_KEY = "accountId"
        }
    }
