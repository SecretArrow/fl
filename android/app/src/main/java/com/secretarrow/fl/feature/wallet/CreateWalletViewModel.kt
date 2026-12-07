package com.secretarrow.fl.feature.wallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.data.repo.WalletRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Step wizard state for creating a wallet. The account is created by
 * [generate] (phrase generated + stored encrypted by the repository); the
 * phrase is then shown via [reveal] and confirmed with [confirmSaved].
 */
data class CreateWalletUiState(
    val words: Int = 12,
    val name: String = "",
    val account: WalletAccount? = null,
    val mnemonic: String? = null,
    val revealed: Boolean = false,
    val savedConfirmed: Boolean = false,
    val creating: Boolean = false,
    val error: String? = null,
    val existingCount: Int = 0,
)

@HiltViewModel
class CreateWalletViewModel
    @Inject
    constructor(
        private val walletRepo: WalletRepository,
    ) : ViewModel() {
        private val state = MutableStateFlow(CreateWalletUiState())
        val uiState: StateFlow<CreateWalletUiState> = state.asStateFlow()

        init {
            viewModelScope.launch {
                walletRepo.accounts.collect { accounts ->
                    state.update { it.copy(existingCount = accounts.size) }
                }
            }
        }

        /** Chooses the phrase length (12 or 24 words); locked once generated. */
        fun setWords(words: Int) {
            if (state.value.account == null && (words == 12 || words == 24)) {
                state.update { it.copy(words = words) }
            }
        }

        fun onNameChange(name: String) {
            if (state.value.account == null) {
                state.update { it.copy(name = name) }
            }
        }

        /** Generates the phrase, creates the encrypted wallet and enters the backup step. */
        fun generate() {
            if (state.value.creating || state.value.account != null) return
            state.update { it.copy(creating = true, error = null) }
            viewModelScope.launch {
                runCatching {
                    val name =
                        state.value.name
                            .trim()
                            .ifBlank { "Account ${state.value.existingCount + 1}" }
                    walletRepo.createWallet(name, state.value.words)
                }.onSuccess { account ->
                    state.update {
                        it.copy(
                            creating = false,
                            account = account,
                            mnemonic = null,
                            revealed = false,
                            savedConfirmed = false,
                        )
                    }
                }.onFailure { e ->
                    state.update { it.copy(creating = false, error = "Could not create the wallet: ${e.message ?: "unknown error"}.") }
                }
            }
        }

        /** Decrypts and shows the recovery phrase of the freshly created account. */
        fun reveal() {
            val account = state.value.account ?: return
            if (state.value.mnemonic != null) return
            viewModelScope.launch {
                runCatching { walletRepo.revealMnemonic(account.id) }
                    .onSuccess { mnemonic -> state.update { it.copy(mnemonic = mnemonic, revealed = true) } }
                    .onFailure { e ->
                        state.update { it.copy(error = "Could not read the recovery phrase: ${e.message ?: "unknown error"}.") }
                    }
            }
        }

        /** "I saved it" acknowledgment; enables the success step. */
        fun confirmSaved() {
            if (state.value.mnemonic != null) state.update { it.copy(savedConfirmed = true) }
        }

        fun dismissError() {
            state.update { it.copy(error = null) }
        }
    }
