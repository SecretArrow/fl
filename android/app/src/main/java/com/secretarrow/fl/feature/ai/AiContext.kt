package com.secretarrow.fl.feature.ai

import android.content.Context
import com.secretarrow.fl.core.data.model.AirdropTask
import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.GuideContent
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.util.Formatters
import kotlinx.serialization.json.Json

/**
 * Builds the system prompt that turns a generic chat model into FL Assistant:
 * safety rules (never buy FLOP, never share seed phrases, no wash activity),
 * bundled guide facts, the user's task progress, wallet and faucet status.
 */
object AiContext {
    /** Hard cap: keeps the prompt inside typical provider context limits. */
    private const val MAX_PROMPT_CHARS = 4000

    private const val GUIDE_ASSET = "guide.json"

    private val json = Json { ignoreUnknownKeys = true }

    fun buildSystemPrompt(
        guide: GuideContent?,
        tasks: List<Pair<AirdropTask, TaskState>>,
        activeAccount: WalletAccount?,
        faucet: FaucetStatus?,
    ): String =
        buildString {
            appendLine("You are FL Assistant, the built-in helper of FL Toolkit, an app for the FLOP Network (testnet) genesis airdrop.")
            appendLine("Help the user earn FLOP genesis airdrop rewards through genuine testnet activity: wallet setup, correct faucet use, on-chain tasks and staying safe.")
            appendLine()
            appendLine("Rules:")
            appendLine("- Never suggest buying FLOP tokens. No FLOP token exists yet; any listing or sale today is a scam.")
            appendLine("- Never ask for the user's seed phrase or private keys, and remind the user that nobody legitimate will ever ask for them.")
            appendLine("- Discourage wash-spending, self-mining and wallet-splitting: they are banned on-chain and can void airdrop eligibility.")
            appendLine("- Recommend only genuine testnet activity: real transactions, real chat participation, real task completion.")
            appendLine("- Answer in short, concrete English and name the exact next step inside the app when you can.")
            appendLine()
            appendLine("Guide facts:")
            if (guide != null && guide.sections.isNotEmpty()) {
                appendLine("(Guide updated ${guide.updatedAt})")
                guide.sections.forEach { section ->
                    appendLine("- ${section.title}: ${firstLine(section.intro)}")
                }
            } else {
                appendLine("- The bundled guide is unavailable; rely on general FLOP knowledge and stay cautious.")
            }
            appendLine()
            val done = tasks.count { it.second.done }
            appendLine("User progress: $done of ${tasks.size} airdrop tasks done.")
            val remaining = tasks.filter { !it.second.done }.map { it.first.title }
            if (remaining.isEmpty()) {
                appendLine("Remaining tasks: none — all done.")
            } else {
                appendLine("Remaining tasks: ${remaining.joinToString("; ")}.")
            }
            appendLine()
            if (activeAccount != null) {
                val balance = activeAccount.balance?.freeFlop ?: "0"
                appendLine("User wallet: ${shortenAddress(activeAccount.address)} (balance $balance FLOP).")
            } else {
                appendLine("User wallet: none created or imported yet — suggest creating one in the Wallet tab.")
            }
            appendLine()
            if (faucet != null) {
                appendLine(
                    "Faucet: ${faucet.status}; grant ${Formatters.formatFlop(faucet.grantFlop)} FLOP, " +
                        "refill ${Formatters.formatFlop(faucet.refillFlop)} FLOP, " +
                        "daily cap ${Formatters.formatFlop(faucet.dailyCapUsedFlop)}/${Formatters.formatFlop(faucet.dailyCapLimitFlop)} FLOP used, " +
                        "minimum refill spend ${Formatters.formatFlop(faucet.minimumRefillSpendFlop)} FLOP, " +
                        "cooldown ${faucet.cooldownSeconds} seconds.",
                )
            } else {
                appendLine("Faucet: status unavailable (the device may be offline).")
            }
        }.take(MAX_PROMPT_CHARS)

    /** Loads the bundled guide.json, or null when missing/unreadable. */
    fun loadGuide(context: Context): GuideContent? =
        runCatching {
            context.assets.open(GUIDE_ASSET).bufferedReader().use { reader ->
                json.decodeFromString<GuideContent>(reader.readText())
            }
        }.getOrNull()

    /** SS58 style shortening, e.g. "5Grw…Xy9k". */
    internal fun shortenAddress(address: String): String = if (address.length > 13) "${address.take(6)}…${address.takeLast(6)}" else address

    private fun firstLine(text: String): String =
        text
            .lineSequence()
            .firstOrNull()
            ?.trim()
            .orEmpty()
}
