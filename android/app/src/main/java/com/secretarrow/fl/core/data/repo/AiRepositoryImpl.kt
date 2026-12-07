package com.secretarrow.fl.core.data.repo

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.AiRole
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.data.model.GuideContent
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.core.rust.FlCoreException
import com.secretarrow.fl.feature.ai.AiContext
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * DataStore keys for the AI feature. [ACTIVE_CONFIG] ("ai_active_config") is shared
 * with [SettingsRepositoryImpl], which mirrors AppSettings.activeAiConfigId into it;
 * this key is the single source of truth for the active provider id.
 */
internal object AiRepoKeys {
    val CONFIGS = stringPreferencesKey("ai_configs")
    val SESSIONS = stringPreferencesKey("ai_sessions")
    val ACTIVE_CONFIG = stringPreferencesKey("ai_active_config")
}

/** {"enc":"<base64>"} wrapper marking an encrypted API key. */
@Serializable
private data class EncryptedApiKey(
    val enc: String,
)

/**
 * [AiRepository] persisting provider configs and chat sessions as JSON lists in
 * DataStore. API keys are encrypted with [CryptoVault] (Android Keystore envelope
 * encryption) and stored as {"enc":"<base64>"} wrappers inside the config JSON.
 *
 * A key that cannot be decrypted anymore (e.g. Keystore reset after a restore)
 * throws on read so the UI can ask the user to re-enter it. `send` builds the
 * FL Assistant system prompt through [AiContext] from the bundled guide, airdrop
 * progress, the active wallet and faucet status, then calls the Rust core.
 */
@Singleton
class AiRepositoryImpl
    @Inject
    constructor(
        private val bridge: FlCoreBridge,
        private val vault: CryptoVault,
        private val dataStore: DataStore<Preferences>,
        private val walletRepo: WalletRepository,
        private val airdropRepo: AirdropRepository,
        @ApplicationContext context: Context,
    ) : AiRepository {
        private val appContext = context.applicationContext
        private var cachedGuide: GuideContent? = null
        private var guideLoaded = false

        override val configs: Flow<List<AiProviderConfig>> =
            dataStore.data.map { prefs ->
                decodeConfigs(prefs[AiRepoKeys.CONFIGS])
            }

        override val activeConfig: Flow<AiProviderConfig?> =
            dataStore.data.map { prefs ->
                prefs[AiRepoKeys.ACTIVE_CONFIG]?.let { activeId ->
                    decodeConfigs(prefs[AiRepoKeys.CONFIGS]).firstOrNull { it.id == activeId }
                }
            }

        override val sessions: Flow<List<ChatSession>> =
            dataStore.data.map { prefs ->
                decodeSessions(prefs[AiRepoKeys.SESSIONS])
            }

        override suspend fun saveConfig(config: AiProviderConfig) {
            dataStore.edit { prefs ->
                val current = decodeConfigs(prefs[AiRepoKeys.CONFIGS])
                val stored = config.copy(apiKey = encryptKey(config.apiKey))
                val updated =
                    if (current.any { it.id == config.id }) {
                        current.map { if (it.id == config.id) stored else it }
                    } else {
                        current + stored
                    }
                prefs[AiRepoKeys.CONFIGS] = json.encodeToString(updated)
                if (prefs[AiRepoKeys.ACTIVE_CONFIG] == null) {
                    prefs[AiRepoKeys.ACTIVE_CONFIG] = config.id
                }
            }
        }

        override suspend fun deleteConfig(id: String) {
            dataStore.edit { prefs ->
                val remaining = decodeConfigs(prefs[AiRepoKeys.CONFIGS]).filterNot { it.id == id }
                prefs[AiRepoKeys.CONFIGS] = json.encodeToString(remaining)
                if (prefs[AiRepoKeys.ACTIVE_CONFIG] == id) {
                    prefs.remove(AiRepoKeys.ACTIVE_CONFIG)
                }
            }
        }

        override suspend fun setActiveConfig(id: String?) {
            dataStore.edit { prefs ->
                if (id == null) {
                    prefs.remove(AiRepoKeys.ACTIVE_CONFIG)
                } else {
                    prefs[AiRepoKeys.ACTIVE_CONFIG] = id
                }
            }
        }

        override suspend fun newSession(): ChatSession {
            val session =
                ChatSession(
                    id = UUID.randomUUID().toString(),
                    title = "New chat",
                    createdAt = System.currentTimeMillis(),
                )
            saveSession(session)
            return session
        }

        override suspend fun deleteSession(id: String) {
            dataStore.edit { prefs ->
                val remaining = decodeSessions(prefs[AiRepoKeys.SESSIONS]).filterNot { it.id == id }
                prefs[AiRepoKeys.SESSIONS] = json.encodeToString(remaining)
            }
        }

        override suspend fun send(
            sessionId: String,
            userMessage: String,
        ): ChatSession =
            withContext(Dispatchers.IO) {
                val active =
                    currentActiveConfig()
                        ?: error("No AI provider configured")
                val session =
                    decodeSessions(dataStore.data.first()[AiRepoKeys.SESSIONS])
                        .firstOrNull { it.id == sessionId }
                        ?: error("Chat session not found")
                val history = session.messages.filter { it.role != AiRole.System }
                val systemPrompt = buildSystemPrompt()
                val result =
                    bridge.aiChat(
                        active,
                        listOf(AiMessage(role = AiRole.System, content = systemPrompt)) +
                            history +
                            AiMessage(role = AiRole.User, content = userMessage),
                    )
                val updated =
                    session.copy(
                        title = if (history.isEmpty()) userMessage.take(48) else session.title,
                        messages =
                            history +
                                AiMessage(role = AiRole.User, content = userMessage) +
                                AiMessage(role = AiRole.Assistant, content = result.content),
                    )
                saveSession(updated)
                updated
            }

        override suspend fun testConfig(config: AiProviderConfig): Boolean = bridge.aiModels(config).isNotEmpty()

        private suspend fun currentActiveConfig(): AiProviderConfig? {
            val prefs = dataStore.data.first()
            val activeId = prefs[AiRepoKeys.ACTIVE_CONFIG] ?: return null
            return decodeConfigs(prefs[AiRepoKeys.CONFIGS]).firstOrNull { it.id == activeId }
        }

        private suspend fun buildSystemPrompt(): String {
            val guide = guideSnapshot()
            val tasks =
                runCatching { airdropRepo.taskWithProgress().first() }
                    .getOrDefault(emptyList())
            val account = runCatching { walletRepo.activeAccount.first() }.getOrNull()
            val faucet = runCatching { bridge.faucetStatus() }.getOrNull()
            return AiContext.buildSystemPrompt(guide, tasks, account, faucet)
        }

        private fun guideSnapshot(): GuideContent? {
            if (!guideLoaded) {
                cachedGuide = AiContext.loadGuide(appContext)
                guideLoaded = true
            }
            return cachedGuide
        }

        private suspend fun saveSession(session: ChatSession) {
            dataStore.edit { prefs ->
                val current = decodeSessions(prefs[AiRepoKeys.SESSIONS])
                val updated =
                    if (current.any { it.id == session.id }) {
                        current.map { if (it.id == session.id) session else it }
                    } else {
                        current + session
                    }
                prefs[AiRepoKeys.SESSIONS] = json.encodeToString(updated)
            }
        }

        private fun decodeConfigs(raw: String?): List<AiProviderConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            val stored =
                runCatching { json.decodeFromString<List<AiProviderConfig>>(raw) }
                    .getOrDefault(emptyList())
            return stored.map { it.copy(apiKey = decryptKey(it.apiKey)) }
        }

        private fun decodeSessions(raw: String?): List<ChatSession> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { json.decodeFromString<List<ChatSession>>(raw) }.getOrDefault(emptyList())
        }

        private fun encryptKey(plainKey: String): String {
            if (plainKey.isBlank()) return plainKey
            val blob =
                Base64.encodeToString(
                    vault.encrypt(plainKey.toByteArray(Charsets.UTF_8)),
                    Base64.NO_WRAP,
                )
            return json.encodeToString(EncryptedApiKey(enc = blob))
        }

        private fun decryptKey(stored: String): String {
            if (!stored.trimStart().startsWith("{")) return stored
            val wrapper =
                runCatching { json.decodeFromString<EncryptedApiKey>(stored) }.getOrNull()
                    ?: return stored
            val blob =
                runCatching {
                    // java.util.Base64 is strict (any invalid character throws),
                    // unlike android.util.Base64 which can tolerate some input.
                    java.util.Base64
                        .getDecoder()
                        .decode(wrapper.enc)
                }.getOrNull()
                    ?: throw FlCoreException("Stored AI API key is malformed. Re-enter it in Settings.")
            return try {
                String(vault.decrypt(blob), Charsets.UTF_8)
            } catch (t: Throwable) {
                throw FlCoreException("Stored AI API key could not be decrypted. Re-enter it in Settings.")
            }
        }

        companion object {
            private val json = Json { ignoreUnknownKeys = true }
        }
    }
