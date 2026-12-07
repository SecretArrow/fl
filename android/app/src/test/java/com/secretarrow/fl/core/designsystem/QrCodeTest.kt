package com.secretarrow.fl.core.designsystem

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QrCodeTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * zxing-core is a plain JVM dependency, so the exact production encode parameters
     * (33x33, quiet zone 1) can be asserted deterministically without any Android API.
     */
    @Test
    fun `zxing encodes a wallet address into a deterministic 33x33 matrix`() {
        val writer = QRCodeWriter()
        val data = "5GrwmaFNkTzQ2AbCdEfGh"
        val hints = mapOf(EncodeHintType.MARGIN to 1)

        val bits = writer.encode(data, BarcodeFormat.QR_CODE, 33, 33, hints)
        val again = writer.encode(data, BarcodeFormat.QR_CODE, 33, 33, hints)

        assertEquals(33, bits.width)
        assertEquals(33, bits.height)
        assertTrue("same data must encode to the same matrix", bits == again)
    }

    @Test
    fun `the QrCode composable renders a 180dp square`() {
        composeRule.setContent {
            FlTheme {
                QrCode(data = "https://faucet.flop.network", modifier = Modifier.testTag("qr"))
            }
        }

        composeRule.onNodeWithTag("qr").assertIsDisplayed()
        composeRule.onNodeWithTag("qr").assertWidthIsAtLeast(180.dp)
        composeRule.onNodeWithTag("qr").assertHeightIsAtLeast(180.dp)
    }

    @Test
    fun `the QrCode composable accepts a custom payload without crashing`() {
        composeRule.setContent {
            FlTheme { QrCode(data = "5GrwmaFNkTzQ2AbCdEfGh", modifier = Modifier.testTag("qr-addr")) }
        }

        composeRule.onNodeWithTag("qr-addr").assertIsDisplayed()
    }
}
