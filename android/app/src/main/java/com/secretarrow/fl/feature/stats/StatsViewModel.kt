package com.secretarrow.fl.feature.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import com.secretarrow.fl.core.data.repo.StatsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class StatsViewModel
    @Inject
    constructor(
        private val statsRepo: StatsRepository,
    ) : ViewModel() {
        data class UiState(
            val stats: NetworkStats? = null,
            val leaderboard: List<MinerInfo> = emptyList(),
            val loading: Boolean = true,
            val error: String? = null,
        )

        private data class RefreshState(
            val loading: Boolean = true,
            val error: String? = null,
        )

        private val refreshState = MutableStateFlow(RefreshState())

        val uiState: StateFlow<UiState> =
            combine(
                statsRepo.cached,
                statsRepo.leaderboard,
                refreshState,
            ) { stats, leaderboard, refresh ->
                UiState(
                    stats = stats,
                    leaderboard = leaderboard.take(LEADERBOARD_LIMIT),
                    loading = refresh.loading && stats == null,
                    error = refresh.error,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

        init {
            refresh()
        }

        /** Fetches fresh stats (cached on success); failures surface as [UiState.error]. */
        fun refresh() {
            viewModelScope.launch {
                refreshState.value = RefreshState(loading = true)
                try {
                    statsRepo.refresh()
                    refreshState.value = RefreshState(loading = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    refreshState.value =
                        RefreshState(
                            loading = false,
                            error = e.message?.take(200)?.ifBlank { null } ?: "Network stats are unavailable",
                        )
                }
            }
        }

        private companion object {
            const val LEADERBOARD_LIMIT = 12
        }
    }
