package com.secretarrow.fl.core.rust

import com.secretarrow.fl.core.data.model.AccountBalance
import com.secretarrow.fl.core.data.model.AiChatResult
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.CoreVersion
import com.secretarrow.fl.core.data.model.DidKey
import com.secretarrow.fl.core.data.model.FaucetClaimResult
import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Uniform failure from the Rust core. */
class FlCoreException(
    message: String,
) : Exception(message)

/**
 * Provider-agnostic gateway to the shared Rust core. Production uses [RustFlCoreBridge]
 * (JNI); tests and previews inject fakes. All functions run on the IO dispatcher and
 * translate the JSON envelope into typed results or throw [FlCoreException].
 */
interface FlCoreBridge {
    suspend fun version(): CoreVersion

    suspend fun generateMnemonic(words: Int = 12): String

    suspend fun verifyMnemonic(mnemonic: String): Boolean

    suspend fun importWallet(mnemonic: String): String // returns SS58 address; throws on invalid

    suspend fun balance(address: String): AccountBalance

    suspend fun faucetStatus(): FaucetStatus

    suspend fun faucetClaim(address: String): FaucetClaimResult

    suspend fun networkStats(): NetworkStats

    suspend fun leaderboard(): List<MinerInfo>

    suspend fun aiChat(
        config: AiProviderConfig,
        messages: List<AiMessage>,
    ): AiChatResult

    suspend fun aiModels(config: AiProviderConfig): List<String>

    suspend fun createDid(): DidKey

    suspend fun didSign(
        secretHex: String,
        message: String,
    ): String

    suspend fun technocoreSignedUrl(
        secretHex: String,
        room: String,
        nick: String,
        text: String,
    ): String
}

// ---------------------------------------------------------------------------
// JSON wire envelope (matches core/src/jni.rs)
// ---------------------------------------------------------------------------

private val json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

@Singleton
class RustFlCoreBridge
    @Inject
    constructor() : FlCoreBridge {
        private suspend fun <T> call(block: () -> T): T = withContext(Dispatchers.IO) { block() }

        private inline fun <reified T> decode(result: String): T {
            val env = json.decodeFromString<Envelope>(result)
            if (!env.ok) throw FlCoreException(env.error ?: "Unknown core error")
            return json.decodeFromString<T>(result)
        }

        override suspend fun version(): CoreVersion =
            call {
                val r = json.decodeFromString<CoreVersionPayload>(FlCore.nativeVersion())
                if (!r.ok) throw FlCoreException(r.error ?: "version failed") else r
            }.toModel()

        override suspend fun generateMnemonic(words: Int): String =
            call {
                val r = json.decodeFromString<MnemonicPayload>(FlCore.nativeGenerateMnemonic(words))
                if (!r.ok) throw FlCoreException(r.error ?: "generateMnemonic failed") else r
            }.mnemonic!!

        override suspend fun verifyMnemonic(mnemonic: String): Boolean =
            call {
                val r = json.decodeFromString<VerifyPayload>(FlCore.nativeVerifyMnemonic(mnemonic))
                if (!r.ok) throw FlCoreException(r.error ?: "verify failed") else r
            }.valid == true

        override suspend fun importWallet(mnemonic: String): String =
            call {
                val r = json.decodeFromString<WalletPayload>(FlCore.nativeImportWallet(mnemonic))
                if (!r.ok) throw FlCoreException(r.error ?: "import failed") else r
            }.address!!

        override suspend fun balance(address: String): AccountBalance =
            call {
                val r = json.decodeFromString<BalancePayload>(FlCore.nativeBalance(address))
                if (!r.ok) throw FlCoreException(r.error ?: "balance failed") else r
            }.toModel(address)

        override suspend fun faucetStatus(): FaucetStatus =
            call {
                val r = json.decodeFromString<FaucetStatusPayload>(FlCore.nativeFaucetStatus())
                if (!r.ok) throw FlCoreException(r.error ?: "faucetStatus failed") else r
            }.toModel()

        override suspend fun faucetClaim(address: String): FaucetClaimResult =
            call {
                val r = json.decodeFromString<FaucetClaimPayload>(FlCore.nativeFaucetClaim(address))
                if (!r.ok) throw FlCoreException(r.error ?: "faucetClaim failed") else r
            }.toModel()

        override suspend fun networkStats(): NetworkStats =
            call {
                val r = json.decodeFromString<NetworkStatsPayload>(FlCore.nativeNetworkStats())
                if (!r.ok) throw FlCoreException(r.error ?: "networkStats failed") else r
            }.toModel()

        override suspend fun leaderboard(): List<MinerInfo> =
            call {
                val r = json.decodeFromString<LeaderboardPayload>(FlCore.nativeLeaderboard())
                if (!r.ok) throw FlCoreException(r.error ?: "leaderboard failed") else r
            }.miners.orEmpty().map { it.toModel() }

        override suspend fun aiChat(
            config: AiProviderConfig,
            messages: List<AiMessage>,
        ): AiChatResult =
            call {
                val cfg = json.encodeToString(config)
                val msgs = json.encodeToString(messages)
                val r = json.decodeFromString<AiChatPayload>(FlCore.nativeAiChat(cfg, msgs))
                if (!r.ok) throw FlCoreException(r.error ?: "aiChat failed") else r
            }.toModel()

        override suspend fun aiModels(config: AiProviderConfig): List<String> =
            call {
                val r = json.decodeFromString<AiModelsPayload>(FlCore.nativeAiModels(json.encodeToString(config)))
                if (!r.ok) throw FlCoreException(r.error ?: "aiModels failed") else r
            }.models.orEmpty()

        override suspend fun createDid(): DidKey =
            call {
                val r = json.decodeFromString<DidPayload>(FlCore.nativeDidCreate())
                if (!r.ok) throw FlCoreException(r.error ?: "didCreate failed") else r
            }.toModel()

        override suspend fun didSign(
            secretHex: String,
            message: String,
        ): String =
            call {
                val r = json.decodeFromString<SignaturePayload>(FlCore.nativeDidSign(secretHex, message))
                if (!r.ok) throw FlCoreException(r.error ?: "didSign failed") else r
            }.signature!!

        override suspend fun technocoreSignedUrl(
            secretHex: String,
            room: String,
            nick: String,
            text: String,
        ): String =
            call {
                val r =
                    json.decodeFromString<UrlPayload>(
                        FlCore.nativeTechnocoreSignedUrl(secretHex, room, nick, text),
                    )
                if (!r.ok) throw FlCoreException(r.error ?: "technocoreSignedUrl failed") else r
            }.url!!
    }

// ---------------------------------------------------------------------------
// Wire payloads (mirror of core/src/jni.rs response structs)
// ---------------------------------------------------------------------------

@Serializable
internal data class CoreVersionPayload(
    val ok: Boolean,
    val error: String? = null,
    val version: String? = null,
    val network: String? = null,
    val chain: String? = null,
    val ss58Format: Int? = null,
    val tokenSymbol: String? = null,
    val tokenDecimals: Int? = null,
) {
    fun toModel() =
        CoreVersion(
            version = version ?: "unknown",
            network = network ?: "flop_testnet",
            chain = chain ?: "FLOP Testnet",
            ss58Format = ss58Format ?: 42,
            tokenSymbol = tokenSymbol ?: "FLOP",
            tokenDecimals = tokenDecimals ?: 18,
        )
}

@Serializable
internal data class MnemonicPayload(
    val ok: Boolean,
    val error: String? = null,
    val mnemonic: String? = null,
)

@Serializable
internal data class VerifyPayload(
    val ok: Boolean,
    val error: String? = null,
    val valid: Boolean? = null,
)

@Serializable
internal data class WalletPayload(
    val ok: Boolean,
    val error: String? = null,
    val address: String? = null,
    val publicKey: String? = null,
)

@Serializable
internal data class BalancePayload(
    val ok: Boolean,
    val error: String? = null,
    val address: String? = null,
    val freeFlop: String? = null,
    val reservedFlop: String? = null,
    val freePlanck: String? = null,
    val nonce: Long? = null,
) {
    fun toModel(address: String) =
        AccountBalance(
            address = address,
            freeFlop = freeFlop ?: "0",
            reservedFlop = reservedFlop ?: "0",
            nonce = nonce ?: 0L,
        )
}

@Serializable
internal data class FaucetStatusPayload(
    val ok: Boolean,
    val error: String? = null,
    val status: String? = null,
    val balanceFlop: String? = null,
    val dailyCapUsedFlop: String? = null,
    val dailyCapLimitFlop: String? = null,
    val dailyCapRemainingFlop: String? = null,
    val grantFlop: String? = null,
    val refillFlop: String? = null,
    val rolling24hCapFlop: String? = null,
    val minimumRefillSpendFlop: String? = null,
    val chatStarterAvailable: Boolean? = null,
    val chatStarterUrl: String? = null,
    val cooldownSeconds: Long? = null,
    val claimPath: String? = null,
    val faucetUrl: String? = null,
) {
    fun toModel() =
        FaucetStatus(
            status = status ?: "unknown",
            balanceFlop = balanceFlop ?: "0",
            dailyCapUsedFlop = dailyCapUsedFlop ?: "0",
            dailyCapLimitFlop = dailyCapLimitFlop ?: "0",
            dailyCapRemainingFlop = dailyCapRemainingFlop ?: "0",
            grantFlop = grantFlop ?: "0",
            refillFlop = refillFlop ?: "0",
            rolling24hCapFlop = rolling24hCapFlop ?: "0",
            minimumRefillSpendFlop = minimumRefillSpendFlop ?: "0",
            chatStarterAvailable = chatStarterAvailable ?: false,
            chatStarterUrl = chatStarterUrl,
            cooldownSeconds = cooldownSeconds ?: 0L,
            faucetUrl = faucetUrl ?: "https://faucet.flop.network",
        )
}

@Serializable
internal data class FaucetClaimPayload(
    val ok: Boolean,
    val error: String? = null,
    val granted: Boolean? = null,
    val amountFlop: String? = null,
    val requiresWeb: Boolean? = null,
    val url: String? = null,
    val message: String? = null,
) {
    fun toModel() =
        FaucetClaimResult(
            granted = granted ?: false,
            amountFlop = amountFlop,
            requiresWeb = requiresWeb ?: false,
            url = url ?: "https://faucet.flop.network",
            message = message ?: error ?: "",
        )
}

@Serializable
internal data class NetworkStatsPayload(
    val ok: Boolean,
    val error: String? = null,
    val headBlock: Long? = null,
    val feeMultiplier: Double? = null,
    val readyMiners: Int? = null,
    val minEscrowFlop: String? = null,
    val recommendedDailyGrantFlop: String? = null,
    val updatedAt: String? = null,
    val gpusH100e: Double? = null,
    val gpuProviders: Int? = null,
) {
    fun toModel() =
        NetworkStats(
            headBlock = headBlock ?: 0L,
            feeMultiplier = feeMultiplier ?: 0.0,
            readyMiners = readyMiners ?: 0,
            minEscrowFlop = minEscrowFlop ?: "0",
            recommendedDailyGrantFlop = recommendedDailyGrantFlop ?: "0",
            updatedAt = updatedAt,
            gpusH100e = gpusH100e,
            gpuProviders = gpuProviders,
        )
}

@Serializable
internal data class MinerPayload(
    val name: String? = null,
    val operator: String? = null,
    val miner: String? = null,
    val model: String? = null,
    val ready: Boolean? = null,
    val inProgress: Int? = null,
    val latencyMs: Long? = null,
    val minEscrowFlop: String? = null,
) {
    fun toModel() =
        MinerInfo(
            name = name ?: "?",
            operator = operator ?: "?",
            address = miner ?: "",
            model = model ?: "?",
            ready = ready ?: false,
            inProgress = inProgress ?: 0,
            latencyMs = latencyMs ?: 0,
            minEscrowFlop = minEscrowFlop ?: "0",
        )
}

@Serializable
internal data class LeaderboardPayload(
    val ok: Boolean,
    val error: String? = null,
    val miners: List<MinerPayload>? = null,
)

@Serializable
internal data class AiChatPayload(
    val ok: Boolean,
    val error: String? = null,
    val content: String? = null,
    val model: String? = null,
    val promptTokens: Long? = null,
    val completionTokens: Long? = null,
) {
    fun toModel() =
        AiChatResult(
            content = content ?: "",
            model = model ?: "",
            promptTokens = promptTokens ?: 0,
            completionTokens = completionTokens ?: 0,
        )
}

@Serializable
internal data class AiModelsPayload(
    val ok: Boolean,
    val error: String? = null,
    val models: List<String>? = null,
)

@Serializable
internal data class DidPayload(
    val ok: Boolean,
    val error: String? = null,
    val did: String? = null,
    val secret: String? = null,
) {
    fun toModel() =
        DidKey(
            did = did ?: "",
            secretHex = secret ?: "",
        )
}

@Serializable
internal data class SignaturePayload(
    val ok: Boolean,
    val error: String? = null,
    val signature: String? = null,
)

@Serializable
internal data class UrlPayload(
    val ok: Boolean,
    val error: String? = null,
    val url: String? = null,
)
