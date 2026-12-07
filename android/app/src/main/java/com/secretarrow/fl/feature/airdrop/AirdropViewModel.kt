package com.secretarrow.fl.feature.airdrop

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.AirdropTask
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.util.Formatters
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One task combined with its done state. */
data class AirdropTaskItem(
    val task: AirdropTask,
    val done: Boolean,
)

/** One category with its (filter-applied) tasks. */
data class AirdropCategorySection(
    val category: TaskCategory,
    val items: List<AirdropTaskItem>,
)

/** Airdrop tab UI state (Loading / Content / Error with retry). */
sealed interface AirdropUiState {
    data object Loading : AirdropUiState

    data class Content(
        val sections: List<AirdropCategorySection>,
        val selectedFilter: TaskCategory?,
        val doneCount: Int,
        val totalCount: Int,
        val hasWallet: Boolean,
        val rules: List<String>,
    ) : AirdropUiState

    data class Error(
        val message: String,
    ) : AirdropUiState
}

/**
 * Airdrop checklist: tasks grouped by category with progress, optimistic
 * toggling, category filtering and the hardcoded anti-abuse rules.
 */
@HiltViewModel
class AirdropViewModel
    @Inject
    constructor(
        private val airdropRepo: AirdropRepository,
        private val walletRepo: WalletRepository,
    ) : ViewModel() {
        private val filter = MutableStateFlow<TaskCategory?>(null)
        private val pending = MutableStateFlow<Map<String, TaskState>>(emptyMap())
        private val retryTick = MutableStateFlow(0)

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<AirdropUiState> =
            retryTick
                .flatMapLatest<Int, AirdropUiState> {
                    combine(
                        airdropRepo.tasks,
                        airdropRepo.progress,
                        walletRepo.accounts,
                        filter,
                        pending,
                    ) { catalog, progress, accounts, selected, pendingOverlay ->
                        val effective =
                            if (pendingOverlay.isEmpty()) {
                                progress
                            } else {
                                progress.toMutableMap().apply {
                                    pendingOverlay.forEach { (id, pendingState) ->
                                        if (progress[id]?.done != pendingState.done) put(id, pendingState)
                                    }
                                }
                            }
                        AirdropUiState.Content(
                            sections =
                                TaskCategory.entries
                                    .filter { category -> selected == null || category == selected }
                                    .mapNotNull { category ->
                                        catalog.filter { it.category == category }.takeIf { it.isNotEmpty() }?.let { tasks ->
                                            AirdropCategorySection(
                                                category = category,
                                                items = tasks.map { AirdropTaskItem(task = it, done = effective[it.id]?.done ?: false) },
                                            )
                                        }
                                    },
                            selectedFilter = selected,
                            doneCount = catalog.count { effective[it.id]?.done == true },
                            totalCount = catalog.size,
                            hasWallet = accounts.isNotEmpty(),
                            rules = ANTI_ABUSE_RULES,
                        )
                    }
                }.catch { emit(AirdropUiState.Error("Could not load the task list. ${it.message ?: ""}".trim())) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AirdropUiState.Loading)

        /** null selects every category. */
        fun setFilter(category: TaskCategory?) {
            filter.value = category
        }

        /**
         * Marks a task done/undone. The UI reflects it immediately through the
         * [pending] overlay while the repository write lands in DataStore.
         */
        fun toggleTask(
            taskId: String,
            done: Boolean,
        ) {
            pending.value = pending.value + (
                taskId to
                    TaskState(
                        taskId = taskId,
                        done = done,
                        doneAtEpochMs = if (done) Formatters.epochOfNow() else null,
                    )
            )
            viewModelScope.launch {
                try {
                    airdropRepo.setDone(taskId, done)
                } finally {
                    pending.value = pending.value - taskId
                }
            }
        }

        /** Re-collects the underlying flows (retry action for the Error state). */
        fun retry() {
            retryTick.value = retryTick.value + 1
        }

        companion object {
            /** Anti-abuse rules that must always be shown with the task list. */
            val ANTI_ABUSE_RULES: List<String> =
                listOf(
                    "Self-mining is banned — Agent vouchers come from genuine inference, not from mining to wallets you control.",
                    "Wash-spending is not credited — circular or simulated transactions never count toward voucher eligibility.",
                    "Wallet splitting is not allowed — spreading one identity across multiple wallets to farm vouchers disqualifies the entire allocation.",
                    "Refill mechanics: at least 0.5 FLOP of settled inference spend unlocks a 10 FLOP refill, capped at 10 FLOP per 24 hours (86400s cooldown).",
                )
        }
    }
