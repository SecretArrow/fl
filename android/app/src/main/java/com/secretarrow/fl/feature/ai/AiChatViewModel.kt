package com.secretarrow.fl.feature.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.data.repo.AiRepository
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.rust.FlCoreBridge
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class AiChatViewModel
    @Inject
    constructor(
        private val aiRepo: AiRepository,
        walletRepo: WalletRepository,
        airdropRepo: AirdropRepository,
        private val bridge: FlCoreBridge,
    ) : ViewModel() {
        data class UiState(
            val sessions: List<ChatSession> = emptyList(),
            val activeSessionId: String? = null,
            val messages: List<AiMessage> = emptyList(),
            val sending: Boolean = false,
            val providerReady: Boolean = false,
            val error: String? = null,
            val connectionWarning: String? = null,
            val availableModels: List<String> = emptyList(),
            val selectedModel: String? = null,
            val contextSummary: String? = null,
        )

        private val _uiState = MutableStateFlow(UiState())
        val uiState: StateFlow<UiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                aiRepo.sessions.collect { list ->
                    val sorted = list.sortedByDescending { it.createdAt }
                    _uiState.update { state ->
                        val activeId =
                            state.activeSessionId
                                ?.takeIf { id -> sorted.any { it.id == id } }
                                ?: sorted.firstOrNull()?.id
                        state.copy(
                            sessions = sorted,
                            activeSessionId = activeId,
                            messages = sorted.firstOrNull { it.id == activeId }?.messages.orEmpty(),
                        )
                    }
                }
            }
            viewModelScope.launch {
                aiRepo.activeConfig
                    .catch {
                        _uiState.update {
                            it.copy(
                                providerReady = false,
                                connectionWarning = "Stored AI API key could not be decrypted. Re-enter it in Settings.",
                            )
                        }
                        emit(null)
                    }.collect { config ->
                        _uiState.update {
                            it.copy(
                                providerReady = config != null,
                                selectedModel = config?.model,
                                availableModels = if (config == null) emptyList() else it.availableModels,
                            )
                        }
                        if (config != null) {
                            testConnection(config)
                        }
                    }
            }
            viewModelScope.launch {
                val tasks = runCatching { airdropRepo.taskWithProgress().first() }.getOrDefault(emptyList())
                val account = runCatching { walletRepo.activeAccount.first() }.getOrNull()
                val done = tasks.count { it.second.done }
                val summary =
                    buildString {
                        append("$done/${tasks.size} airdrop tasks done")
                        account?.let { acc ->
                            append(" · ${AiContext.shortenAddress(acc.address)}")
                            acc.balance?.let { balance -> append(" · ${balance.freeFlop} FLOP") }
                        }
                    }
                _uiState.update { it.copy(contextSummary = summary) }
            }
        }

        /** Sends [text] in the active session, creating one first if needed. */
        fun send(text: String) {
            val trimmed = text.trim()
            val current = _uiState.value
            if (trimmed.isEmpty() || current.sending || !current.providerReady) return
            viewModelScope.launch {
                _uiState.update { it.copy(sending = true, error = null) }
                try {
                    val sessionId = current.activeSessionId ?: aiRepo.newSession().id
                    aiRepo.send(sessionId, trimmed)
                    _uiState.update { it.copy(sending = false) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(
                            sending = false,
                            error =
                                "Message failed: ${e.message ?: "unknown error"}. " +
                                    "Check your connection and API key, then try again.",
                        )
                    }
                }
            }
        }

        fun newSession() {
            viewModelScope.launch {
                val session = aiRepo.newSession()
                _uiState.update { it.copy(activeSessionId = session.id, messages = emptyList(), error = null) }
            }
        }

        fun selectSession(id: String) {
            _uiState.update { state ->
                state.copy(
                    activeSessionId = id,
                    messages =
                        state.sessions
                            .firstOrNull { it.id == id }
                            ?.messages
                            .orEmpty(),
                    error = null,
                )
            }
        }

        fun deleteSession(id: String) {
            viewModelScope.launch {
                aiRepo.deleteSession(id)
                _uiState.update { state ->
                    if (state.activeSessionId == id) {
                        state.copy(activeSessionId = null, messages = emptyList())
                    } else {
                        state
                    }
                }
            }
        }

        /** Persists [model] as the active provider's model id. */
        fun selectModel(model: String) {
            viewModelScope.launch {
                _uiState.update { it.copy(selectedModel = model) }
                runCatching {
                    val config = aiRepo.activeConfig.firstOrNull() ?: return@runCatching
                    if (config.model != model) {
                        aiRepo.saveConfig(config.copy(model = model))
                    }
                }
            }
        }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        private suspend fun testConnection(config: AiProviderConfig) {
            try {
                val models = bridge.aiModels(config)
                _uiState.update { it.copy(availableModels = models, connectionWarning = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        availableModels = emptyList(),
                        connectionWarning = "AI connection check failed: ${e.message ?: "unknown error"}",
                    )
                }
            }
        }
    }
