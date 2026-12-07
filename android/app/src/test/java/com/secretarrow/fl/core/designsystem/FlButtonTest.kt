package com.secretarrow.fl.core.designsystem

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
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
class FlButtonTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `primary button shows its label and reports clicks`() {
        var clicks = 0
        composeRule.setContent { FlTheme { FlButton(text = "Claim from faucet", onClick = { clicks++ }) } }

        composeRule.onNodeWithText("Claim from faucet").assertIsEnabled()
        composeRule.onNodeWithText("Claim from faucet").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `primary button can be disabled`() {
        var clicks = 0
        composeRule.setContent { FlTheme { FlButton(text = "Claim from faucet", onClick = { clicks++ }, enabled = false) } }

        composeRule.onNodeWithText("Claim from faucet").assertIsNotEnabled()
    }

    @Test
    fun `outlined button shows its label and reports clicks`() {
        var clicks = 0
        composeRule.setContent { FlTheme { FlOutlinedButton(text = "Import wallet", onClick = { clicks++ }) } }

        composeRule.onNodeWithText("Import wallet").assertIsEnabled()
        composeRule.onNodeWithText("Import wallet").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `text button shows its label and reports clicks`() {
        var clicks = 0
        composeRule.setContent { FlTheme { FlTextButton(text = "Open full guide", onClick = { clicks++ }) } }

        composeRule.onNodeWithText("Open full guide").assertIsEnabled()
        composeRule.onNodeWithText("Open full guide").performClick()
        assertEquals(1, clicks)
    }
}
