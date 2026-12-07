package com.secretarrow.fl.core.data.repo

import com.secretarrow.fl.core.data.model.AccountBalance
import com.secretarrow.fl.core.data.model.AirdropTask
import com.secretarrow.fl.core.data.model.AiChatResult
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.data.model.DidKey
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.data.model.WalletAccount
import kotlinx.coroutines.flow.Flow

/**
 * Wallet management. Seed phrases are encrypted at rest via CryptoVault
 * (Android Keystore) — never in plain DataStore, never logged.
 */
interface WalletRepository {
    val accounts: Flow<List<WalletAccount>>
    val activeAccount: Flow<WalletAccount?>

    suspend fun createWallet(name: String, words: Int): WalletAccount
    suspend fun importWallet(name: String, mnemonic: String): WalletAccount
    suspend fun setActive(id: String)
    suspend fun delete(id: String)
    suspend fun revealMnemonic(id: String): String
    suspend fun refreshBalance(id: String): WalletAccount
    suspend fun getAccount(id: String): WalletAccount?

    /** App-level did:key for the technocore signed lane (created lazily). */
    suspend fun did(): DidKey
}

/** Bundled airdrop task catalog + per-task progress. */
interface AirdropRepository {
    val tasks: Flow<List<AirdropTask>>
    val progress: Flow<Map<String, TaskState>>
    fun taskWithProgress(): Flow<List<Pair<AirdropTask, TaskState>>>
    suspend fun setDone(taskId: String, done: Boolean)
    suspend fun doneCount(): Int
}

/** Network stats with disk cache + bundled fallback. */
interface StatsRepository {
    val cached: Flow<NetworkStats?>
    val leaderboard: Flow<List<MinerInfo>>
    suspend fun refresh(): NetworkStats
}

/** AI provider configs and chat sessions. API keys stored encrypted. */
interface AiRepository {
    val configs: Flow<List<AiProviderConfig>>
    val activeConfig: Flow<AiProviderConfig?>
    val sessions: Flow<List<ChatSession>>
    suspend fun saveConfig(config: AiProviderConfig)
    suspend fun deleteConfig(id: String)
    suspend fun setActiveConfig(id: String?)
    suspend fun newSession(): ChatSession
    suspend fun deleteSession(id: String)
    suspend fun send(sessionId: String, userMessage: String): ChatSession
    suspend fun testConfig(config: AiProviderConfig): Boolean
}

/** User settings. */
interface SettingsRepository {
    val settings: Flow<com.secretarrow.fl.core.data.model.AppSettings>
    suspend fun update(transform: (com.secretarrow.fl.core.data.model.AppSettings) -> com.secretarrow.fl.core.data.model.AppSettings)
}
