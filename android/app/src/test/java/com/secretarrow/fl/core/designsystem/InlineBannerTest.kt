package com.secretarrow.fl.core.designsystem

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InlineBannerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `an error banner shows its message text`() {
        composeRule.setContent { FlTheme { InlineBanner(text = "Balance refresh failed", severity = BannerSeverity.Error) } }

        composeRule.onNodeWithText("Balance refresh failed").assertIsDisplayed()
    }

    @Test
    fun `a success banner shows its message text`() {
        composeRule.setContent { FlTheme { InlineBanner(text = "Faucet claim granted", severity = BannerSeverity.Success) } }

        composeRule.onNodeWithText("Faucet claim granted").assertIsDisplayed()
    }

    @Test
    fun `the default severity is info and still renders the text`() {
        composeRule.setContent { FlTheme { InlineBanner(text = "Syncing network stats…") } }

        composeRule.onNodeWithText("Syncing network stats…").assertIsDisplayed()
    }

    @Test
    fun `a warning banner renders the safety warning used on the guide screen`() {
        composeRule.setContent {
            FlTheme { InlineBanner(text = "Never share your seed phrase.", severity = BannerSeverity.Warning) }
        }

        composeRule.onNodeWithText("Never share your seed phrase.").assertIsDisplayed()
    }

    @Test
    fun `a banner renders an inline action and reports its clicks`() {
        var clicks = 0
        composeRule.setContent {
            FlTheme {
                InlineBanner(
                    text = "Create a testnet wallet to start completing tasks.",
                    severity = BannerSeverity.Info,
                    action = { FlTextButton(text = "Create wallet", onClick = { clicks++ }) },
                )
            }
        }

        composeRule.onNodeWithText("Create wallet").assertIsDisplayed()
        composeRule.onNodeWithText("Create wallet").performClick()
        composeRule.onNodeWithText("Create wallet").performClick()
        assertEquals(2, clicks)
    }
}
