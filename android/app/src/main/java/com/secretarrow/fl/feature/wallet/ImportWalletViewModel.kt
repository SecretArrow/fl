package com.secretarrow.fl.feature.wallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.rust.FlCoreBridge
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Import wizard state. [valid] is null while unchecked/unverifiable, true when
 * the core verified the phrase live, false for an invalid phrase.
 */
data class ImportWalletUiState(
    val mnemonic: String = "",
    val name: String = "",
    val checking: Boolean = false,
    val valid: Boolean? = null,
    val importing: Boolean = false,
    val importedAccount: WalletAccount? = null,
    val error: String? = null,
)

@HiltViewModel
class ImportWalletViewModel
    @Inject
    constructor(
        private val walletRepo: WalletRepository,
        private val bridge: FlCoreBridge,
    ) : ViewModel() {
        private val state = MutableStateFlow(ImportWalletUiState())
        val uiState: StateFlow<ImportWalletUiState> = state.asStateFlow()

        private var verifyJob: Job? = null

        /** Updates the phrase and (debounced) re-verifies it live via the core. */
        fun onMnemonicChange(value: String) {
            if (state.value.importedAccount != null) return
            state.update { it.copy(mnemonic = value, valid = null) }
            verifyJob?.cancel()
            if (value.isBlank()) return
            verifyJob =
                viewModelScope.launch {
                    state.update { it.copy(checking = true) }
                    delay(400)
                    val valid = runCatching { bridge.verifyMnemonic(value.trim()) }.getOrNull()
                    state.update { it.copy(checking = false, valid = valid) }
                }
        }

        fun onNameChange(value: String) {
            state.update { it.copy(name = value) }
        }

        /** Imports the verified phrase; the screen navigates on [ImportWalletUiState.importedAccount]. */
        fun import() {
            val current = state.value
            if (current.importing || current.importedAccount != null) return
            if (current.valid != true) {
                state.update { it.copy(error = "This recovery phrase is not valid. Check every word and try again.") }
                return
            }
            state.update { it.copy(importing = true, error = null) }
            viewModelScope.launch {
                runCatching {
                    val name =
                        state.value.name
                            .trim()
                            .ifBlank { "Imported wallet" }
                    walletRepo.importWallet(name, state.value.mnemonic.trim())
                }.onSuccess { account ->
                    state.update { it.copy(importing = false, importedAccount = account) }
                }.onFailure { e ->
                    state.update { it.copy(importing = false, error = "Could not import the wallet: ${e.message ?: "unknown error"}.") }
                }
            }
        }

        fun dismissError() {
            state.update { it.copy(error = null) }
        }
    }
