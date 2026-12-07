package com.secretarrow.fl.core.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiRole
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.rust.FlCoreException
import com.secretarrow.fl.testing.FakeAirdropRepository
import com.secretarrow.fl.testing.FakeCryptoVault
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.newTestDataStore
import com.secretarrow.fl.testing.testAiProviderConfig
import com.secretarrow.fl.testing.testTask
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiRepositoryImplTest {
    private lateinit var bridge: FakeFlCoreBridge
    private lateinit var vault: CryptoVault
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var walletRepo: FakeWalletRepository
    private lateinit var airdropRepo: FakeAirdropRepository
    private lateinit var repo: AiRepositoryImpl

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        bridge = FakeFlCoreBridge()
        vault = FakeCryptoVault()
        dataStore = newTestDataStore("ai")
        walletRepo = FakeWalletRepository()
        airdropRepo = FakeAirdropRepository()
        repo = AiRepositoryImpl(bridge, vault, dataStore, walletRepo, airdropRepo, context)

        // The system prompt is built from the fake task progress and the real bundled guide.
        airdropRepo.tasksFlow.value = listOf(testTask(id = "t1"), testTask(id = "t2"))
        airdropRepo.progressFlow.value = mapOf("t1" to TaskState(taskId = "t1", done = true))
    }

    @Test
    fun `saveConfig stores the api key encrypted, never in plain text`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1", apiKey = "sk-super-secret-key"))

            val raw = dataStore.data.first()[AiRepoKeys.CONFIGS]!!
            // The wrapper is JSON-escaped inside the config list, so the quotes
            // around "enc" appear as \" — match the field name loosely.
            assertTrue(raw.contains("enc"))
            assertFalse(raw.contains("sk-super-secret-key"))
        }

    @Test
    fun `configs flow returns the decrypted api key`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1", apiKey = "sk-super-secret-key"))

            val configs = repo.configs.first()
            assertEquals(1, configs.size)
            assertEquals("sk-super-secret-key", configs.single().apiKey)
        }

    @Test
    fun `the first saved config becomes the active one`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))

            assertEquals("cfg-1", repo.activeConfig.first()?.id)
            assertEquals("cfg-1", dataStore.data.first()[AiRepoKeys.ACTIVE_CONFIG])
        }

    @Test
    fun `saving the same id replaces the config instead of duplicating it`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1", model = "old-model"))
            repo.saveConfig(testAiProviderConfig(id = "cfg-1", model = "new-model"))

            val configs = repo.configs.first()
            assertEquals(1, configs.size)
            assertEquals("new-model", configs.single().model)
        }

    @Test
    fun `deleting the active config clears the active selection`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))
            repo.deleteConfig("cfg-1")

            assertNull(repo.activeConfig.first())
            assertNull(dataStore.data.first()[AiRepoKeys.ACTIVE_CONFIG])
            assertTrue(repo.configs.first().isEmpty())
        }

    @Test
    fun `setActiveConfig null clears the active id`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))
            repo.setActiveConfig("cfg-1")

            repo.setActiveConfig(null)

            assertNull(repo.activeConfig.first())
        }

    @Test
    fun `newSession creates a chat and deleteSession removes it`() =
        runTest {
            val session = repo.newSession()

            assertEquals("New chat", session.title)
            assertEquals(listOf(session.id), repo.sessions.first().map { it.id })

            repo.deleteSession(session.id)
            assertTrue(repo.sessions.first().isEmpty())
        }

    @Test
    fun `send fails without a configured provider`() =
        runTest {
            val session = repo.newSession()

            try {
                repo.send(session.id, "hello")
                error("expected IllegalStateException")
            } catch (expected: IllegalStateException) {
                assertEquals("No AI provider configured", expected.message)
            }
        }

    @Test
    fun `send fails for an unknown session`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))

            try {
                repo.send("missing-session", "hello")
                error("expected IllegalStateException")
            } catch (expected: IllegalStateException) {
                assertEquals("Chat session not found", expected.message)
            }
        }

    @Test
    fun `send builds the FL Assistant system prompt and appends the user message`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))
            val session = repo.newSession()

            val updated = repo.send(session.id, "hello")

            // Exactly one core call with [System prompt, User message].
            assertEquals(1, bridge.aiChatCalls.size)
            val (_, messages) = bridge.aiChatCalls.single()
            assertEquals(2, messages.size)
            assertEquals(AiRole.System, messages.first().role)
            val systemPrompt = messages.first().content
            assertTrue(systemPrompt.contains("You are FL Assistant"))
            assertTrue(systemPrompt.contains("(Guide updated 2026-12-07)"))
            assertTrue(systemPrompt.contains("User progress: 1 of 2 airdrop tasks done."))
            assertEquals(AiRole.User, messages.last().role)
            assertEquals("hello", messages.last().content)
            // The returned session is the visible chat: user + assistant, no system turn.
            assertEquals(listOf(AiRole.User, AiRole.Assistant), updated.messages.map { it.role })
            assertEquals("hello", updated.title)
            assertTrue(
                updated.messages
                    .last()
                    .content
                    .isNotEmpty(),
            )
        }

    @Test
    fun `send keeps prior history, filters system turns and keeps the session title`() =
        runTest {
            repo.saveConfig(testAiProviderConfig(id = "cfg-1"))
            val session =
                ChatSession(
                    id = "seeded-session",
                    title = "New chat",
                    createdAt = 0L,
                    messages =
                        listOf(
                            AiMessage(role = AiRole.System, content = "stale system prompt"),
                            AiMessage(role = AiRole.User, content = "q1"),
                            AiMessage(role = AiRole.Assistant, content = "a1"),
                        ),
                )
            dataStore.edit { prefs -> prefs[AiRepoKeys.SESSIONS] = json.encodeToString(listOf(session)) }

            val updated = repo.send("seeded-session", "q2")

            val (_, messages) = bridge.aiChatCalls.single()
            assertEquals(
                listOf(AiRole.System, AiRole.User, AiRole.Assistant, AiRole.User),
                messages.map { it.role },
            )
            assertEquals("q1", messages[1].content)
            assertEquals("New chat", updated.title) // history was not empty, title unchanged
        }

    @Test
    fun `stored api key that is not base64 fails with a clear message`() =
        runTest {
            val config = testAiProviderConfig(id = "cfg-1", apiKey = "{\"enc\":\"this is not base64!!!\"}")
            dataStore.edit { prefs -> prefs[AiRepoKeys.CONFIGS] = json.encodeToString(listOf(config)) }

            try {
                repo.configs.first()
                error("expected FlCoreException")
            } catch (expected: FlCoreException) {
                assertEquals("Stored AI API key is malformed. Re-enter it in Settings.", expected.message)
            }
        }

    @Test
    fun `stored api key that no longer decrypts fails with a clear message`() =
        runTest {
            val config = testAiProviderConfig(id = "cfg-1", apiKey = "{\"enc\":\"QUFBQQ==\"}") // valid base64, not a vault blob
            dataStore.edit { prefs -> prefs[AiRepoKeys.CONFIGS] = json.encodeToString(listOf(config)) }

            try {
                repo.configs.first()
                error("expected FlCoreException")
            } catch (expected: FlCoreException) {
                assertEquals("Stored AI API key could not be decrypted. Re-enter it in Settings.", expected.message)
            }
        }

    @Test
    fun `testConfig asks the core for the model list`() =
        runTest {
            val config = testAiProviderConfig(id = "cfg-1")
            assertTrue(repo.testConfig(config))

            bridge.aiModelsResult = emptyList()
            assertFalse(repo.testConfig(config))
            assertEquals(listOf(config, config), bridge.aiModelsCalls)
        }
}
