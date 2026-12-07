package com.secretarrow.fl.feature.airdrop

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.data.repo.AiRepository
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.data.repo.StatsRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.designsystem.FlTheme
import com.secretarrow.fl.core.notifications.Notifier
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.di.BindsModule
import com.secretarrow.fl.testing.FakeAiRepository
import com.secretarrow.fl.testing.FakeAirdropRepository
import com.secretarrow.fl.testing.FakeCryptoVault
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeNotifier
import com.secretarrow.fl.testing.FakeSettingsRepository
import com.secretarrow.fl.testing.FakeStatsRepository
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.HiltTestActivity
import com.secretarrow.fl.testing.RecordingNav
import com.secretarrow.fl.testing.testTask
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The real AirdropScreen with its Hilt-created AirdropViewModel, but with every repository
 * interface replaced by in-memory fakes (all bindings of [com.secretarrow.fl.di.BindsModule]).
 */
@UninstallModules(BindsModule::class)
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = dagger.hilt.android.testing.HiltTestApplication::class, sdk = [36])
class AirdropScreenTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    @BindValue
    @JvmField
    val bridge: FlCoreBridge = FakeFlCoreBridge()

    @BindValue
    @JvmField
    val vault: CryptoVault = FakeCryptoVault()

    @BindValue
    @JvmField
    val walletRepo: WalletRepository = FakeWalletRepository()

    // The @BindValue must expose the INTERFACE type (the real BindsModule is
    // uninstalled); the concrete fake stays reachable through this field.
    private val fakeAirdrop = FakeAirdropRepository()

    @BindValue
    @JvmField
    val airdropRepo: AirdropRepository = fakeAirdrop

    @BindValue
    @JvmField
    val statsRepo: StatsRepository = FakeStatsRepository()

    @BindValue
    @JvmField
    val aiRepo: AiRepository = FakeAiRepository()

    @BindValue
    @JvmField
    val settingsRepo: SettingsRepository = FakeSettingsRepository()

    @BindValue
    @JvmField
    val notifier: Notifier = FakeNotifier()

    private val nav = RecordingNav()

    @Before
    fun setUp() {
        hiltRule.inject()
        fakeAirdrop.tasksFlow.value =
            listOf(
                testTask(id = "buat-dompet", title = "Buat dompet khusus untuk FLOP testnet"),
                testTask(id = "klaim-faucet", title = "Klaim FLOP testnet pertama Anda dari faucet"),
            )
        fakeAirdrop.progressFlow.value = mapOf("buat-dompet" to TaskState(taskId = "buat-dompet", done = true))
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(30_000) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun airdropScreen_showsProgressHeaderAndTasks() {
        composeRule.setContent { FlTheme { AirdropScreen(nav) } }

        waitForText("Airdrop progress")
        composeRule.onNodeWithText("Airdrop progress").assertIsDisplayed()
        waitForText("1 of 2 tasks done")
        assertTrue(
            composeRule.onAllNodesWithText("1 of 2 tasks done", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        waitForText("Buat dompet khusus untuk FLOP testnet")
        // The task list is a LazyColumn: scroll it so the second task is composed.
        composeRule
            .onNodeWithTag("airdrop_list")
            .performScrollToNode(hasText("Klaim FLOP testnet pertama Anda dari faucet"))
        composeRule.onNodeWithText("Klaim FLOP testnet pertama Anda dari faucet").assertIsDisplayed()
    }

    @Test
    fun airdropScreen_showsTheCreateWalletBannerWithoutAWallet() {
        composeRule.setContent { FlTheme { AirdropScreen(nav) } }

        waitForText("Create a testnet wallet to start completing tasks.")
        composeRule
            .onNodeWithText("Create a testnet wallet to start completing tasks.", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Create wallet").assertIsDisplayed()
    }

    @Test
    fun airdropScreen_createWalletBannerNavigatesToTheWizard() {
        composeRule.setContent { FlTheme { AirdropScreen(nav) } }

        waitForText("Create wallet")
        composeRule.onNodeWithText("Create wallet").performClick()

        composeRule.waitUntil(5_000) { "create-wallet" in nav.opened }
        assertEquals(listOf("create-wallet"), nav.opened)
    }

    @Test
    fun airdropScreen_togglingATaskCheckboxCallsTheRepository() {
        composeRule.setContent { FlTheme { AirdropScreen(nav) } }

        composeRule
            .onNodeWithTag("airdrop_list")
            .performScrollToNode(hasTestTag("task_done_klaim-faucet"))
        // The toggle lives on the checkbox, not the title text.
        composeRule.onNodeWithTag("task_done_klaim-faucet").performClick()

        composeRule.waitUntil(5_000) { fakeAirdrop.setDoneCalls.isNotEmpty() }
        assertEquals(listOf("klaim-faucet" to true), fakeAirdrop.setDoneCalls)
    }

    @Test
    fun airdropScreen_filterChipsShowAllCategories() {
        composeRule.setContent { FlTheme { AirdropScreen(nav) } }

        waitForText("Airdrop progress")
        // Category labels also appear on tasks, so match the first node only.
        composeRule.onAllNodesWithText("All").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Setup").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Daily").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Advanced").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Safety").onFirst().assertIsDisplayed()
    }
}
