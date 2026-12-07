package com.secretarrow.fl.core.data.model

import kotlinx.serialization.Serializable

/** Core/chain metadata reported by the Rust core. */
@Serializable
data class CoreVersion(
    val version: String,
    val network: String,
    val chain: String,
    val ss58Format: Int,
    val tokenSymbol: String,
    val tokenDecimals: Int,
)

/** On-chain balance of one address (decimal strings to avoid float loss). */
@Serializable
data class AccountBalance(
    val address: String,
    val freeFlop: String,
    val reservedFlop: String,
    val nonce: Long,
)

/** Live faucet status summarized from https://faucet.flop.network/limits. */
@Serializable
data class FaucetStatus(
    val status: String,
    val balanceFlop: String,
    val dailyCapUsedFlop: String,
    val dailyCapLimitFlop: String,
    val dailyCapRemainingFlop: String,
    val grantFlop: String,
    val refillFlop: String,
    val rolling24hCapFlop: String,
    val minimumRefillSpendFlop: String,
    val chatStarterAvailable: Boolean,
    val chatStarterUrl: String?,
    val cooldownSeconds: Long,
    val faucetUrl: String,
)

/** Result of trying to claim from the faucet. */
@Serializable
data class FaucetClaimResult(
    val granted: Boolean,
    val amountFlop: String?,
    val requiresWeb: Boolean,
    val url: String,
    val message: String,
)

/** Aggregate network stats (flopmesh live + gpus snapshot). */
@Serializable
data class NetworkStats(
    val headBlock: Long,
    val feeMultiplier: Double,
    val readyMiners: Int,
    val minEscrowFlop: String,
    val recommendedDailyGrantFlop: String,
    val updatedAt: String?,
    val gpusH100e: Double?,
    val gpuProviders: Int?,
)

/** One ready miner from the public leaderboard. */
@Serializable
data class MinerInfo(
    val name: String,
    val operator: String,
    val address: String,
    val model: String,
    val ready: Boolean,
    val inProgress: Int,
    val latencyMs: Long,
    val minEscrowFlop: String,
)

/** Ed25519 did:key identity (technocore signed lane). */
@Serializable
data class DidKey(
    val did: String,
    val secretHex: String,
)

// ---------------------------------------------------------------------------
// Wallet
// ---------------------------------------------------------------------------

/** A wallet stored on-device; the seed phrase lives encrypted in the vault. */
@Serializable
data class WalletAccount(
    val id: String,
    val name: String,
    val address: String,
    val publicKeyHex: String,
    val createdAt: Long,
    val balance: AccountBalance? = null,
)

// ---------------------------------------------------------------------------
// Airdrop tasks
// ---------------------------------------------------------------------------

enum class TaskCategory { Setup, Daily, Advanced, Safety }

enum class TaskDifficulty { Easy, Medium, Hard }

@Serializable
data class TaskLink(
    val label: String,
    val url: String,
)

@Serializable
data class AirdropTask(
    val id: String,
    val category: TaskCategory,
    val title: String,
    val description: String,
    val detail: String? = null,
    val links: List<TaskLink> = emptyList(),
    val difficulty: TaskDifficulty = TaskDifficulty.Easy,
)

@Serializable
data class TaskState(
    val taskId: String,
    val done: Boolean,
    val doneAtEpochMs: Long? = null,
)

// ---------------------------------------------------------------------------
// Guide (bundled content, docs/content/guide.json)
// ---------------------------------------------------------------------------

@Serializable
data class GuideStep(
    val title: String,
    val body: String,
    val links: List<TaskLink> = emptyList(),
)

@Serializable
data class GuideSection(
    val id: String,
    val title: String,
    val intro: String,
    val steps: List<GuideStep>,
    val links: List<TaskLink> = emptyList(),
)

@Serializable
data class GuideContent(
    val updatedAt: String,
    val sections: List<GuideSection>,
)

// ---------------------------------------------------------------------------
// AI providers & chat
// ---------------------------------------------------------------------------

@Serializable
enum class AiProviderType { OpenRouter, NvidiaNim, Custom }

@Serializable
data class AiProviderConfig(
    val id: String,
    val type: AiProviderType,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val temperature: Double = 0.4,
    val maxTokens: Long = 2048,
) {
    val displayBaseUrl: String get() =
        if (type == AiProviderType.OpenRouter) {
            "openrouter.ai/api/v1"
        } else if (type == AiProviderType.NvidiaNim) {
            "integrate.api.nvidia.com/v1"
        } else {
            baseUrl
        }
}

@Serializable
enum class AiRole { User, Assistant, System }

@Serializable
data class AiMessage(
    val role: AiRole,
    val content: String,
)

@Serializable
data class AiChatResult(
    val content: String,
    val model: String,
    val promptTokens: Long,
    val completionTokens: Long,
)

@Serializable
data class ChatSession(
    val id: String,
    val title: String,
    val createdAt: Long,
    val messages: List<AiMessage> = emptyList(),
)

// ---------------------------------------------------------------------------
// App settings
// ---------------------------------------------------------------------------

@Serializable
data class NotificationPrefs(
    val dailyReminderEnabled: Boolean = true,
    val reminderHour: Int = 9,
    val reminderMinute: Int = 0,
    val faucetReminderEnabled: Boolean = true,
    val snapshotAlertsEnabled: Boolean = true,
)

@Serializable
data class AppSettings(
    val firstRunDone: Boolean = false,
    val appLockEnabled: Boolean = false,
    val notifications: NotificationPrefs = NotificationPrefs(),
    val activeAiConfigId: String? = null,
)
