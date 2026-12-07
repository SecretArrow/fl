package com.secretarrow.fl.feature.stats

import com.secretarrow.fl.testing.FakeStatsRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.networkError
import com.secretarrow.fl.testing.testMinerInfo
import com.secretarrow.fl.testing.testNetworkStats
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class StatsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val statsRepo = FakeStatsRepository()

    @Test
    fun `initial state shows cached stats after the first refresh`() =
        runTest {
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)

            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(980_903L, state.stats?.headBlock)
            assertEquals(204, state.stats?.readyMiners)
            assertTrue(!state.loading)
            assertNull(state.error)
        }

    @Test
    fun `leaderboard is limited to twelve miners`() =
        runTest {
            statsRepo.leaderboardFlow.value = (1..15).map { testMinerInfo("miner-$it") }
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)

            advanceUntilIdle()

            assertEquals(12, vm.uiState.value.leaderboard.size)
            assertEquals(
                "miner-1",
                vm.uiState.value.leaderboard
                    .first()
                    .name,
            )
        }

    @Test
    fun `a failed refresh surfaces the error message`() =
        runTest {
            statsRepo.refreshImpl = { throw networkError() }
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)

            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals("offline (test)", state.error)
            assertTrue(!state.loading)
            assertNull(state.stats)
        }

    @Test
    fun `a failed refresh without a message falls back to a generic error`() =
        runTest {
            statsRepo.refreshImpl = { throw IllegalStateException() }
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)

            advanceUntilIdle()

            assertEquals("Network stats are unavailable", vm.uiState.value.error)
        }

    @Test
    fun `a blank error message is replaced by the generic error`() =
        runTest {
            statsRepo.refreshImpl = { throw IllegalStateException(" ") }
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)

            advanceUntilIdle()

            assertEquals("Network stats are unavailable", vm.uiState.value.error)
        }

    @Test
    fun `a successful retry clears the error`() =
        runTest {
            val vm = StatsViewModel(statsRepo)
            collectInBackground(vm)
            advanceUntilIdle()

            statsRepo.refreshImpl = { throw networkError() }
            vm.refresh()
            advanceUntilIdle()
            assertEquals("offline (test)", vm.uiState.value.error)

            statsRepo.refreshImpl = { testNetworkStats(headBlock = 42).also { statsRepo.cachedFlow.value = it } }
            vm.refresh()
            advanceUntilIdle()

            assertEquals(
                42L,
                vm.uiState.value.stats
                    ?.headBlock,
            )
            assertNull(vm.uiState.value.error)
            assertEquals(3, statsRepo.refreshCalls.size)
        }

    @Test
    fun `uiState reports loading until stats have arrived`() =
        runTest {
            // Before any subscription and refresh, the initial UiState defaults to loading.
            val vm = StatsViewModel(statsRepo)

            assertTrue(vm.uiState.value.loading)
            assertEquals(null, vm.uiState.value.stats)

            collectInBackground(vm)
            advanceUntilIdle()

            assertTrue(!vm.uiState.value.loading)
            assertEquals(
                980_903L,
                vm.uiState.value.stats
                    ?.headBlock,
            )
        }

    /**
     * uiState is a stateIn(WhileSubscribed) flow, so tests keep a background collector
     * alive to make the sharing (and uiState.value) reflect emissions.
     */
    private fun TestScope.collectInBackground(vm: StatsViewModel) {
        val states = mutableListOf<StatsViewModel.UiState>()
        backgroundScope.launch { vm.uiState.toList(states) }
    }
}
