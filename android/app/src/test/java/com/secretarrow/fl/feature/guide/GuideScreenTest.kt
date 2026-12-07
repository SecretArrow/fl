package com.secretarrow.fl.feature.guide

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.secretarrow.fl.core.designsystem.FlTheme
import com.secretarrow.fl.testing.HiltTestActivity
import com.secretarrow.fl.testing.RecordingNav
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The real GuideScreen with the real GuideViewModel (Hilt-created with the application
 * context) loading the bundled guide.json, hosted in a Hilt test activity.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = dagger.hilt.android.testing.HiltTestApplication::class, sdk = [36])
class GuideScreenTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    private val nav = RecordingNav()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun guideScreen_showsTheBundledGuide() {
        composeRule.setContent { FlTheme { GuideScreen(nav) } }

        waitForText("FLOP field guide")
        composeRule.onNodeWithText("FLOP field guide").assertIsDisplayed()
        waitForText("Never share your seed phrase")
        composeRule.onNodeWithText("Never share your seed phrase", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Bundled 2026-12-07", substring = true).assertIsDisplayed()
    }

    @Test
    fun guideScreen_expandsTheSecondSectionOnTap() {
        composeRule.setContent { FlTheme { GuideScreen(nav) } }

        waitForText("Cara ikut, langkah demi langkah")
        composeRule.onNodeWithText("Cara ikut, langkah demi langkah").performScrollTo()
        composeRule.onNodeWithText("Cara ikut, langkah demi langkah").performClick()

        waitForText("Langkah 1: Buat dompet testnet")
        assertTrue(
            composeRule
                .onAllNodesWithText("Langkah 1: Buat dompet testnet", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }

    @Test
    fun guideScreen_firstSectionStartsExpanded() {
        composeRule.setContent { FlTheme { GuideScreen(nav) } }

        waitForText("Apa itu FLOP Network dan airdrop genesis?")
        assertTrue(
            composeRule
                .onAllNodesWithText("FLOP Network saat ini berjalan sebagai testnet publik", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }
}
