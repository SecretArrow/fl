package com.secretarrow.fl

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.secretarrow.fl.core.designsystem.FlTheme
import com.secretarrow.fl.nav.FlRoot
import dagger.hilt.android.AndroidEntryPoint

/**
 * Single-activity app. Compose renders edge-to-edge; every screen is responsible for
 * consuming window insets (status bar on top, gesture nav bar at the bottom) so nothing
 * ever overlaps the system bars. Deep links (fl://airdrop etc.) are forwarded to the nav.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val deepLinkState = androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        deepLinkState.value = intent?.toDeepLinkRoute()
        setContent {
            val route by deepLinkState
            FlTheme {
                FlRoot(deepLinkRoute = route, onDeepLinkConsumed = { deepLinkState.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        deepLinkState.value = intent.toDeepLinkRoute()
    }
}

/** Maps an intent to a deep-link route string like "airdrop", or null. */
private fun Intent.toDeepLinkRoute(): String? = data?.host
