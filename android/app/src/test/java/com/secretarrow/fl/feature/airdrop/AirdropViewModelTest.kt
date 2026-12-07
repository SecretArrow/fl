package com.secretarrow.fl.feature.airdrop

import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.testing.FakeAirdropRepository
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.testAccount
import com.secretarrow.fl.testing.testTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AirdropViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val airdropRepo = FakeAirdropRepository()
    private val walletRepo = FakeWalletRepository()

    private fun seedCatalog() {
        airdropRepo.tasksFlow.value =
            listOf(
                testTask(id = "s1", category = TaskCategory.Setup, title = "Create a wallet"),
                testTask(id = "d1", category = TaskCategory.Daily, title = "Claim faucet"),
                testTask(id = "a1", category = TaskCategory.Advanced, title = "Understand planck"),
            )
        airdropRepo.progressFlow.value = mapOf("s1" to TaskState(taskId = "s1", done = true))
    }

    @Test
    fun `content groups tasks by category in enum order`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            val state = content(vm)

            assertEquals(
                listOf(TaskCategory.Setup, TaskCategory.Daily, TaskCategory.Advanced),
                state.sections.map { it.category },
            )
            assertEquals(
                listOf("Create a wallet"),
                state.sections
                    .first()
                    .items
                    .map { it.task.title },
            )
            assertTrue(
                state.sections
                    .first()
                    .items
                    .single()
                    .done,
            )
            assertFalse(
                state.sections[1]
                    .items
                    .single()
                    .done,
            )
        }

    @Test
    fun `content counts done and total tasks and exposes the anti-abuse rules`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            val state = content(vm)

            assertEquals(1, state.doneCount)
            assertEquals(3, state.totalCount)
            assertEquals(AirdropViewModel.ANTI_ABUSE_RULES, state.rules)
            assertTrue(state.rules.any { it.contains("Self-mining is banned") })
            assertTrue(state.rules.any { it.contains("0.5 FLOP") })
        }

    @Test
    fun `hasWallet follows the wallet list`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            assertFalse(content(vm).hasWallet)

            walletRepo.accountsFlow.value = listOf(testAccount())
            advanceUntilIdle()

            assertTrue(content(vm).hasWallet)
        }

    @Test
    fun `a category filter keeps only that section`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            vm.setFilter(TaskCategory.Daily)
            advanceUntilIdle()
            val state = content(vm)

            assertEquals(listOf(TaskCategory.Daily), state.sections.map { it.category })
            assertEquals(TaskCategory.Daily, state.selectedFilter)
            assertEquals(1, state.doneCount) // doneCount counts the whole catalog
            assertEquals(3, state.totalCount)

            vm.setFilter(null)
            advanceUntilIdle()

            assertEquals(null, content(vm).selectedFilter)
            assertEquals(3, content(vm).sections.size)
        }

    @Test
    fun `toggleTask optimistically shows done before the repository write lands`() =
        runTest {
            seedCatalog()
            val gate = CompletableDeferred<Unit>()
            airdropRepo.setDoneGate = gate
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            vm.toggleTask("d1", done = true)
            advanceUntilIdle()

            // The write is still gated, but the UI already shows the task as done.
            assertEquals(1, airdropRepo.setDoneCalls.size)
            val optimistic = content(vm)
            assertTrue(
                optimistic.sections[1]
                    .items
                    .single()
                    .done,
            )
            assertEquals(2, optimistic.doneCount)

            gate.complete(Unit)
            advanceUntilIdle()

            val settled = content(vm)
            assertTrue(
                settled.sections[1]
                    .items
                    .single()
                    .done,
            )
            assertTrue(
                airdropRepo.progressFlow.value
                    .getValue("d1")
                    .done,
            )
        }

    @Test
    fun `toggleTask persists to the repository and can be undone`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            vm.toggleTask("d1", done = true)
            advanceUntilIdle()
            vm.toggleTask("d1", done = false)
            advanceUntilIdle()

            assertEquals(listOf("d1" to true, "d1" to false), airdropRepo.setDoneCalls)
            val state = content(vm)
            assertFalse(
                state.sections[1]
                    .items
                    .single()
                    .done,
            )
            assertEquals(1, state.doneCount)
        }

    @Test
    fun `retry re-collects the catalog without failing`() =
        runTest {
            seedCatalog()
            val vm = AirdropViewModel(airdropRepo, walletRepo)

            advanceUntilIdle()
            vm.retry()
            advanceUntilIdle()

            assertEquals(3, content(vm).totalCount)
        }

    private suspend fun content(vm: AirdropViewModel): AirdropUiState.Content = vm.uiState.first { it is AirdropUiState.Content } as AirdropUiState.Content
}
