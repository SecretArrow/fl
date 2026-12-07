package com.secretarrow.fl.feature.ai

import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.GuideContent
import com.secretarrow.fl.core.data.model.GuideSection
import com.secretarrow.fl.core.data.model.GuideStep
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.testing.testAccount
import com.secretarrow.fl.testing.testBalance
import com.secretarrow.fl.testing.testFaucetStatus
import com.secretarrow.fl.testing.testTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for the FL Assistant system prompt builder. */
class AiContextTest {
    @Test
    fun `prompt introduces FL Assistant and the safety rules`() {
        val prompt =
            AiContext.buildSystemPrompt(
                guide = null,
                tasks = emptyList(),
                activeAccount = null,
                faucet = null,
            )
        assertTrue(prompt.startsWith("You are FL Assistant"))
        assertTrue(prompt.contains("Never suggest buying FLOP tokens"))
        assertTrue(prompt.contains("Never ask for the user's seed phrase or private keys"))
        assertTrue(prompt.contains("Discourage wash-spending, self-mining and wallet-splitting"))
        assertTrue(prompt.contains("Recommend only genuine testnet activity"))
    }

    @Test
    fun `prompt degrades to a caution line when the guide is unavailable`() {
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), null, null)
        assertTrue(prompt.contains("The bundled guide is unavailable; rely on general FLOP knowledge and stay cautious."))
        assertFalse(prompt.contains("Guide updated"))
    }

    @Test
    fun `prompt lists guide facts from section titles and first intro lines`() {
        val guide =
            guideContent(
                GuideSection(
                    id = "s1",
                    title = "What is the FLOP Network?",
                    intro = "FLOP Network is a public testnet.\nThis second line must be ignored.",
                    steps = listOf(GuideStep(title = "Step A", body = "Body A")),
                ),
                GuideSection(
                    id = "s2",
                    title = "How to join",
                    intro = "Follow the steps in the app.",
                    steps = listOf(GuideStep(title = "Step B", body = "Body B")),
                ),
            )
        val prompt = AiContext.buildSystemPrompt(guide, emptyList(), null, null)
        assertTrue(prompt.contains("(Guide updated 2026-12-07)"))
        assertTrue(prompt.contains("- What is the FLOP Network?: FLOP Network is a public testnet."))
        assertTrue(prompt.contains("- How to join: Follow the steps in the app."))
        assertFalse(prompt.contains("This second line must be ignored."))
    }

    @Test
    fun `prompt summarizes task progress and remaining task titles`() {
        val tasks =
            listOf(
                "setup-1" to true,
                "daily-1" to false,
                "daily-2" to false,
            ).map { (id, done) ->
                testTask(id = id, category = TaskCategory.Daily, title = "Task $id") to TaskState(taskId = id, done = done)
            }
        val prompt = AiContext.buildSystemPrompt(null, tasks, null, null)
        assertTrue(prompt.contains("User progress: 1 of 3 airdrop tasks done."))
        assertTrue(prompt.contains("Remaining tasks: Task daily-1; Task daily-2."))
    }

    @Test
    fun `prompt says all done when no task is left`() {
        val tasks = listOf("a", "b").map { testTask(id = it) to TaskState(taskId = it, done = true) }
        val prompt = AiContext.buildSystemPrompt(null, tasks, null, null)
        assertTrue(prompt.contains("User progress: 2 of 2 airdrop tasks done."))
        assertTrue(prompt.contains("Remaining tasks: none — all done."))
    }

    @Test
    fun `prompt includes the shortened wallet address and free balance`() {
        val account = testAccount().copy(balance = testBalance(freeFlop = "12.5"))
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), account, null)
        assertTrue(prompt.contains("User wallet: 5Grwma…CdEfGh (balance 12.5 FLOP)."))
    }

    @Test
    fun `prompt treats a wallet without balance as zero FLOP`() {
        val account = testAccount(balance = null)
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), account, null)
        assertTrue(prompt.contains("User wallet: 5Grwma…CdEfGh (balance 0 FLOP)."))
    }

    @Test
    fun `prompt suggests creating a wallet when there is none`() {
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), null, null)
        assertTrue(prompt.contains("User wallet: none created or imported yet — suggest creating one in the Wallet tab."))
    }

    @Test
    fun `prompt summarizes the live faucet status`() {
        val faucet = testFaucetStatus()
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), null, faucet)
        assertTrue(
            prompt.contains(
                "Faucet: running; grant 10 FLOP, refill 10 FLOP, " +
                    "daily cap 0.5/10 FLOP used, " +
                    "minimum refill spend 0.5 FLOP, cooldown 86400 seconds.",
            ),
        )
    }

    @Test
    fun `prompt marks the faucet unavailable without a status`() {
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), null, null)
        assertTrue(prompt.contains("Faucet: status unavailable (the device may be offline)."))
    }

    @Test
    fun `shortenAddress keeps short addresses and shortens SS58 addresses`() {
        assertEquals("5GrwmaFNkTzQ2", AiContext.shortenAddress("5GrwmaFNkTzQ2"))
        assertEquals("5Grwma…CdEfGh", AiContext.shortenAddress("5GrwmaFNkTzQ2AbCdEfGh"))
    }

    @Test
    fun `faucet summary reflects the refill mechanics constants`() {
        val faucet: FaucetStatus =
            testFaucetStatus(
                minimumRefillSpendFlop = "0.500",
                refillFlop = "10",
                rolling24hCapFlop = "10.000",
            )
        val prompt = AiContext.buildSystemPrompt(null, emptyList(), null, faucet)
        // 0.500 -> "0.5" and 10.000 -> "10" via the shared amount formatter.
        assertTrue(prompt.contains("minimum refill spend 0.5 FLOP, cooldown 86400 seconds"))
        assertFalse(prompt.contains("0.500"))
    }

    @Test
    fun `prompt stays below the 4000 character safety cap`() {
        val tasks = (1..16).map { testTask(id = "task-$it", title = "Task $it") to TaskState(taskId = "task-$it", done = false) }
        val prompt = AiContext.buildSystemPrompt(guideContent(), tasks, testAccount(balance = testBalance()), testFaucetStatus())
        assertTrue(prompt.length <= 4000)
    }

    private fun guideContent(vararg sections: GuideSection): GuideContent {
        val guideSections =
            if (sections.isEmpty()) {
                (1..5).map { index ->
                    GuideSection(
                        id = "section-$index",
                        title = "Section $index with a reasonably long title for coverage",
                        intro = "Intro line one of section $index.\nSecond line that should not appear in the prompt.",
                        steps = (1..4).map { GuideStep(title = "Step $it", body = "Body $it of section $index") },
                    )
                }
            } else {
                sections.toList()
            }
        return GuideContent(updatedAt = "2026-12-07", sections = guideSections)
    }
}
