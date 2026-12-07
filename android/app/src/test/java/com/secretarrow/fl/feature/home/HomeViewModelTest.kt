package com.secretarrow.fl.feature.home

import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.testing.FakeAirdropRepository
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeSettingsRepository
import com.secretarrow.fl.testing.FakeStatsRepository
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.networkError
import com.secretarrow.fl.testing.testAccount
import com.secretarrow.fl.testing.testBalance
import com.secretarrow.fl.testing.testNotifications
import com.secretarrow.fl.testing.testTask
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val walletRepo = FakeWalletRepository()
    private val airdropRepo = FakeAirdropRepository()
    private val statsRepo = FakeStatsRepository()
    private val settingsRepo = FakeSettingsRepository()
    private val bridge = FakeFlCoreBridge()

    @Test
    fun `content combines account, task progress, faucet and first-run state`() =
        runTest {
            val account = testAccount(id = "acc-1", balance = testBalance(freeFlop = "12.5"))
            walletRepo.accountsFlow.value = listOf(account)
            walletRepo.activeIdFlow.value = account.id
            airdropRepo.tasksFlow.value =
                listOf(
                    testTask(id = "t1", category = TaskCategory.Setup),
                    testTask(id = "t2", category = TaskCategory.Daily),
                    testTask(id = "t3", category = TaskCategory.Daily),
                )
            airdropRepo.progressFlow.value = mapOf("t1" to TaskState(taskId = "t1", done = true))
            settingsRepo.settingsFlow.value =
                AppSettings(
                    firstRunDone = true,
                    notifications = testNotifications(),
                )
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            advanceUntilIdle()
            val state = settledContent(vm)

            assertEquals("acc-1", state.account?.id)
            assertEquals(1, state.tasksDone)
            assertEquals(3, state.tasksTotal)
            assertTrue(state.firstRunDone)
            assertFalse(state.offline)
            assertFalse(state.refreshing)
        }

    @Test
    fun `refresh stores the fresh head block and describes the faucet mechanics`() =
        runTest {
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            advanceUntilIdle()
            val state = settledContent(vm)

            // FakeStatsRepository.refresh() publishes the stats cache.
            assertEquals(980_903L, state.headBlock)
            assertEquals(
                "Spend 0.5 FLOP on real inference to unlock 10 FLOP refills, capped at 10 FLOP per 24 hours.",
                state.faucetSummary,
            )
            assertEquals("running", state.faucet?.status)
        }

    @Test
    fun `an unreachable faucet marks the dashboard offline but keeps content`() =
        runTest {
            bridge.faucetStatusError = networkError()
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            advanceUntilIdle()
            val state = settledContent(vm)

            assertTrue(state.offline)
            assertEquals("", state.faucetSummary)
            assertNull(state.faucet)
        }

    @Test
    fun `a failing stats refresh still marks the dashboard offline`() =
        runTest {
            statsRepo.refreshImpl = { throw networkError() }
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            advanceUntilIdle()
            val state = settledContent(vm)

            assertTrue(state.offline)
        }

    @Test
    fun `refreshBalance is invoked for the active account on refresh`() =
        runTest {
            val account = testAccount(id = "acc-1")
            walletRepo.accountsFlow.value = listOf(account)
            walletRepo.activeIdFlow.value = account.id
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            advanceUntilIdle()

            assertEquals(listOf("acc-1"), walletRepo.refreshBalanceCalls)
        }

    @Test
    fun `uiState starts as Loading before any subscription`() =
        runTest {
            val vm = HomeViewModel(walletRepo, airdropRepo, statsRepo, settingsRepo, bridge)

            assertEquals(HomeUiState.Loading, vm.uiState.value)
        }

    /** First settled content state (refresh finished), skipping the transient one. */
    private suspend fun settledContent(vm: HomeViewModel): HomeUiState.Content = vm.uiState.first { it is HomeUiState.Content && !it.refreshing } as HomeUiState.Content
}
