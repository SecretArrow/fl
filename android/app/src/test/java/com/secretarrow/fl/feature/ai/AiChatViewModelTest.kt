package com.secretarrow.fl.feature.ai

import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiRole
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.testing.FakeAiRepository
import com.secretarrow.fl.testing.FakeAirdropRepository
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.testAccount
import com.secretarrow.fl.testing.testAiProviderConfig
import com.secretarrow.fl.testing.testBalance
import com.secretarrow.fl.testing.testTask
import java.io.IOException
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AiChatViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val aiRepo = FakeAiRepository()
    private val walletRepo = FakeWalletRepository()
    private val airdropRepo = FakeAirdropRepository()
    private val bridge = FakeFlCoreBridge()

    private fun seedProgress() {
        airdropRepo.tasksFlow.value = listOf(testTask(id = "t1"), testTask(id = "t2"), testTask(id = "t3"))
        airdropRepo.progressFlow.value = mapOf("t1" to TaskState(taskId = "t1", done = true))
        walletRepo.accountsFlow.value =
            listOf(
                testAccount(id = "acc-1", balance = testBalance(freeFlop = "12.5")),
            )
        walletRepo.activeIdFlow.value = "acc-1"
    }

    @Test
    fun `the context summary combines task progress, address and balance`() =
        runTest {
            seedProgress()
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()

            assertEquals("1/3 airdrop tasks done · 5Grwma…CdEfGh · 12.5 FLOP", vm.uiState.value.contextSummary)
        }

    @Test
    fun `context summary omits the wallet part when none exists`() =
        runTest {
            airdropRepo.tasksFlow.value = listOf(testTask(id = "t1"))
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()

            assertEquals("0/1 airdrop tasks done", vm.uiState.value.contextSummary)
        }

    @Test
    fun `an active provider readies the chat and lists available models`() =
        runTest {
            aiRepo.activeConfigFlow.value = testAiProviderConfig(id = "cfg-1", model = "old-model")
            bridge.aiModelsResult = listOf("model-a", "model-b")
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            val state = vm.uiState.value

            assertTrue(state.providerReady)
            assertEquals("old-model", state.selectedModel)
            assertEquals(listOf("model-a", "model-b"), state.availableModels)
            assertNull(state.connectionWarning)
        }

    @Test
    fun `a failing connection check sets a warning instead of failing`() =
        runTest {
            aiRepo.activeConfigFlow.value = testAiProviderConfig(id = "cfg-1")
            bridge.aiModelsError = IOException("upstream down")
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals("AI connection check failed: upstream down", state.connectionWarning)
            assertTrue(state.availableModels.isEmpty())
            assertTrue(state.providerReady)
        }

    @Test
    fun `send does nothing without a configured provider`() =
        runTest {
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            vm.send("hello")
            advanceUntilIdle()

            assertTrue(aiRepo.sendCalls.isEmpty())
            assertFalse(vm.uiState.value.sending)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `send creates a session when none is active and appends the chat`() =
        runTest {
            aiRepo.activeConfigFlow.value = testAiProviderConfig(id = "cfg-1")
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            vm.send("hello")
            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(1, aiRepo.sendCalls.size)
            assertEquals(
                "hello" to "hello",
                aiRepo.sendCalls
                    .single()
                    .second
                    .let { it to it },
            )
            assertFalse(state.sending)
            assertNull(state.error)
            assertEquals(listOf(AiRole.User, AiRole.Assistant), state.messages.map { it.role })
            assertEquals(
                "hello",
                state.sessions
                    .single()
                    .messages
                    .first()
                    .content,
            )
        }

    @Test
    fun `send failure surfaces an inline error`() =
        runTest {
            aiRepo.activeConfigFlow.value = testAiProviderConfig(id = "cfg-1")
            aiRepo.sendError = IOException("upstream 500")
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            vm.send("hello")
            advanceUntilIdle()
            val state = vm.uiState.value

            assertFalse(state.sending)
            assertEquals(
                "Message failed: upstream 500. Check your connection and API key, then try again.",
                state.error,
            )
        }

    @Test
    fun `selectSession switches the visible messages`() =
        runTest {
            val sessionA =
                com.secretarrow.fl.core.data.model.ChatSession(
                    id = "s-a",
                    title = "A",
                    createdAt = 0L,
                    messages = listOf(AiMessage(role = AiRole.User, content = "a1")),
                )
            val sessionB =
                com.secretarrow.fl.core.data.model.ChatSession(
                    id = "s-b",
                    title = "B",
                    createdAt = 1L,
                    messages = listOf(AiMessage(role = AiRole.User, content = "b1")),
                )
            aiRepo.sessionsFlow.value = listOf(sessionA, sessionB)
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            // Newest session wins the initial selection.
            assertEquals("s-b", vm.uiState.value.activeSessionId)

            vm.selectSession("s-a")

            assertEquals("s-a", vm.uiState.value.activeSessionId)
            assertEquals(
                listOf("a1"),
                vm.uiState.value.messages
                    .map { it.content },
            )
        }

    @Test
    fun `deleteSession clears the selection when the active one goes away`() =
        runTest {
            val session =
                com.secretarrow.fl.core.data.model.ChatSession(
                    id = "s-a",
                    title = "A",
                    createdAt = 0L,
                    messages = listOf(AiMessage(role = AiRole.User, content = "a1")),
                )
            aiRepo.sessionsFlow.value = listOf(session)
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            assertEquals("s-a", vm.uiState.value.activeSessionId)

            vm.deleteSession("s-a")
            advanceUntilIdle()

            assertNull(vm.uiState.value.activeSessionId)
            assertTrue(
                vm.uiState.value.messages
                    .isEmpty(),
            )
        }

    @Test
    fun `selectModel persists a different model on the active provider`() =
        runTest {
            aiRepo.activeConfigFlow.value = testAiProviderConfig(id = "cfg-1", model = "old-model")
            val vm = AiChatViewModel(aiRepo, walletRepo, airdropRepo, bridge)

            advanceUntilIdle()
            vm.selectModel("new-model")
            advanceUntilIdle()

            assertEquals("new-model", vm.uiState.value.selectedModel)
            assertEquals(listOf("new-model"), aiRepo.saveConfigCalls.map { it.model })
        }
}
