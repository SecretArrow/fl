package com.secretarrow.fl.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.core.data.repo.AiRepository
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.rust.FlCoreBridge
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepo: SettingsRepository,
        private val aiRepo: AiRepository,
        private val bridge: FlCoreBridge,
    ) : ViewModel() {
        /** One saved provider with a display-only masked API key. */
        data class ProviderCardUi(
            val config: AiProviderConfig,
            val maskedKey: String,
        )

        data class TestResult(
            val ok: Boolean,
            val message: String,
        )

        data class UiState(
            val loading: Boolean = true,
            val settings: AppSettings = AppSettings(),
            val providers: List<ProviderCardUi> = emptyList(),
            val activeConfigId: String? = null,
            val testing: Boolean = false,
            val testResult: TestResult? = null,
            val error: String? = null,
        )

        private val _uiState = MutableStateFlow(UiState())
        val uiState: StateFlow<UiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                settingsRepo.settings.collect { settings ->
                    _uiState.update { it.copy(settings = settings, loading = false) }
                }
            }
            viewModelScope.launch {
                aiRepo.configs
                    .catch { e ->
                        _uiState.update {
                            it.copy(
                                error =
                                    "Stored AI providers could not be read (${e.message ?: "unknown error"}). " +
                                        "Re-enter the API keys.",
                            )
                        }
                        emit(emptyList())
                    }.collect { configs ->
                        _uiState.update { state ->
                            state.copy(providers = configs.map { it.toCard() })
                        }
                    }
            }
            viewModelScope.launch {
                aiRepo.activeConfig
                    .catch { emit(null) }
                    .collect { config -> _uiState.update { it.copy(activeConfigId = config?.id) } }
            }
        }

        fun saveProvider(config: AiProviderConfig) {
            viewModelScope.launch {
                try {
                    aiRepo.saveConfig(config)
                    _uiState.update { it.copy(testResult = null) }
                    syncActiveSetting()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Could not save provider: ${e.message ?: "unknown error"}") }
                }
            }
        }

        fun deleteProvider(id: String) {
            viewModelScope.launch {
                try {
                    val wasActive = _uiState.value.activeConfigId == id
                    aiRepo.deleteConfig(id)
                    if (wasActive) {
                        settingsRepo.update { it.copy(activeAiConfigId = null) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Could not delete provider: ${e.message ?: "unknown error"}") }
                }
            }
        }

        fun setActiveProvider(id: String?) {
            viewModelScope.launch {
                try {
                    aiRepo.setActiveConfig(id)
                    settingsRepo.update { it.copy(activeAiConfigId = id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Could not set active provider: ${e.message ?: "unknown error"}") }
                }
            }
        }

        /** Tests the endpoint; the banner shows "Connection OK: N models" or the error. */
        fun testProvider(config: AiProviderConfig) {
            viewModelScope.launch {
                _uiState.update { it.copy(testing = true, testResult = null) }
                val result =
                    try {
                        val models = bridge.aiModels(config)
                        TestResult(ok = true, message = "Connection OK: ${models.size} models")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        TestResult(ok = false, message = "Connection failed: ${e.message ?: "unknown error"}")
                    }
                _uiState.update { it.copy(testing = false, testResult = result) }
            }
        }

        fun setDailyReminder(enabled: Boolean) =
            updateSettings {
                it.copy(notifications = it.notifications.copy(dailyReminderEnabled = enabled))
            }

        fun setFaucetReminder(enabled: Boolean) =
            updateSettings {
                it.copy(notifications = it.notifications.copy(faucetReminderEnabled = enabled))
            }

        fun setSnapshotAlerts(enabled: Boolean) =
            updateSettings {
                it.copy(notifications = it.notifications.copy(snapshotAlertsEnabled = enabled))
            }

        fun setReminderTime(
            hour: Int,
            minute: Int,
        ) = updateSettings {
            it.copy(
                notifications =
                    it.notifications.copy(
                        reminderHour = hour.coerceIn(0, 23),
                        reminderMinute = minute.coerceIn(0, 59),
                    ),
            )
        }

        fun setAppLock(enabled: Boolean) = updateSettings { it.copy(appLockEnabled = enabled) }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        /** Mirrors the repo-side active config into AppSettings.activeAiConfigId. */
        private suspend fun syncActiveSetting() {
            val active = runCatching { aiRepo.activeConfig.first() }.getOrNull()
            settingsRepo.update { s ->
                if (s.activeAiConfigId == active?.id) s else s.copy(activeAiConfigId = active?.id)
            }
        }

        private fun updateSettings(transform: (AppSettings) -> AppSettings) {
            viewModelScope.launch {
                try {
                    settingsRepo.update(transform)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update { it.copy(error = "Could not save settings: ${e.message ?: "unknown error"}") }
                }
            }
        }

        private fun AiProviderConfig.toCard(): ProviderCardUi =
            ProviderCardUi(
                config = this,
                maskedKey = apiKey.takeIf { it.isNotEmpty() }?.let { "••••" + it.takeLast(4) } ?: "No key set",
            )
    }
