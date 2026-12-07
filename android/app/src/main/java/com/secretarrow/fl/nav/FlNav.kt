package com.secretarrow.fl.nav

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshot.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.secretarrow.fl.feature.ai.AiChatScreen
import com.secretarrow.fl.feature.airdrop.AirdropScreen
import com.secretarrow.fl.feature.guide.GuideScreen
import com.secretarrow.fl.feature.home.HomeScreen
import com.secretarrow.fl.feature.settings.SettingsScreen
import com.secretarrow.fl.feature.stats.StatsScreen
import com.secretarrow.fl.feature.wallet.AccountDetailScreen
import com.secretarrow.fl.feature.wallet.CreateWalletScreen
import com.secretarrow.fl.feature.wallet.ImportWalletScreen
import com.secretarrow.fl.feature.wallet.WalletScreen
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// Nav keys (Navigation 3, type-safe, @Serializable)
// ---------------------------------------------------------------------------

@Serializable
data object HomeKey : NavKey

@Serializable
data object WalletKey : NavKey

@Serializable
data object AirdropKey : NavKey

@Serializable
data object StatsKey : NavKey

@Serializable
data object AiKey : NavKey

@Serializable
data object GuideKey : NavKey

@Serializable
data object SettingsKey : NavKey

@Serializable
data object CreateWalletKey : NavKey

@Serializable
data object ImportWalletKey : NavKey

@Serializable
data class AccountDetailKey(
    val accountId: String,
) : NavKey

/** Callbacks that screens use to move around and open external URLs. */
interface Nav {
    fun openGuide()

    fun openSettings()

    fun openWallet()

    fun openAirdrop()

    fun openStats()

    fun openAi()

    fun openCreateWallet()

    fun openImportWallet()

    fun openAccount(accountId: String)

    fun openExternal(url: String)
}

// ---------------------------------------------------------------------------
// Top-level back stack (per-tab history; android/skills common-ui recipe)
// ---------------------------------------------------------------------------

class TopLevelBackStack<T : Any>(
    startKey: T,
) {
    private var topLevelStacks: LinkedHashMap<T, SnapshotStateList<T>> =
        linkedMapOf(
            startKey to mutableStateListOf(startKey),
        )

    var topLevelKey by mutableStateOf(startKey)
        private set

    val backStack = mutableStateListOf(startKey)

    private fun updateBackStack() =
        backStack.apply {
            clear()
            addAll(topLevelStacks.flatMap { it.value })
        }

    fun addTopLevel(key: T) {
        if (topLevelStacks[key] == null) {
            topLevelStacks.put(key, mutableStateListOf(key))
        } else {
            topLevelStacks.apply {
                remove(key)?.let { put(key, it) }
            }
        }
        topLevelKey = key
        updateBackStack()
    }

    fun add(key: T) {
        topLevelStacks[topLevelKey]?.add(key)
        updateBackStack()
    }

    fun removeLast() {
        val removedKey = topLevelStacks[topLevelKey]?.removeLastOrNull()
        topLevelStacks.remove(removedKey)
        topLevelKey = topLevelStacks.keys.last()
        updateBackStack()
    }
}

private class NavImpl(
    private val stack: TopLevelBackStack<Any>,
    private val context: android.content.Context,
) : Nav {
    override fun openGuide() = stack.add(GuideKey)

    override fun openSettings() = stack.add(SettingsKey)

    override fun openWallet() = stack.addTopLevel(WalletKey)

    override fun openAirdrop() = stack.addTopLevel(AirdropKey)

    override fun openStats() = stack.addTopLevel(StatsKey)

    override fun openAi() = stack.addTopLevel(AiKey)

    override fun openCreateWallet() = stack.add(CreateWalletKey)

    override fun openImportWallet() = stack.add(ImportWalletKey)

    override fun openAccount(accountId: String) = stack.add(AccountDetailKey(accountId))

    override fun openExternal(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}

private val TOP_LEVEL_ROUTES: List<Pair<Any, ImageVector>> =
    listOf(
        HomeKey to Icons.Default.Bolt,
        WalletKey to Icons.Default.AccountBalanceWallet,
        AirdropKey to Icons.Default.Checklist,
        StatsKey to Icons.Default.Insights,
        AiKey to Icons.Default.AutoAwesome,
    )

/**
 * App root: bottom navigation with five tabs + NavDisplay. Handles deep links
 * coming from notifications (fl://airdrop etc.).
 */
@Composable
fun FlRoot(
    deepLinkRoute: String?,
    onDeepLinkConsumed: () -> Unit,
) {
    val topLevelBackStack = remember { TopLevelBackStack<Any>(HomeKey) }
    val context = LocalContext.current
    val nav = remember(topLevelBackStack, context) { NavImpl(topLevelBackStack, context) }

    LaunchedEffect(deepLinkRoute) {
        when (deepLinkRoute) {
            "home" -> topLevelBackStack.addTopLevel(HomeKey)
            "wallet" -> topLevelBackStack.addTopLevel(WalletKey)
            "airdrop" -> topLevelBackStack.addTopLevel(AirdropKey)
            "stats" -> topLevelBackStack.addTopLevel(StatsKey)
            "ai" -> topLevelBackStack.addTopLevel(AiKey)
            "guide" -> {
                topLevelBackStack.addTopLevel(HomeKey)
                topLevelBackStack.add(GuideKey)
            }
            "settings" -> {
                topLevelBackStack.addTopLevel(HomeKey)
                topLevelBackStack.add(SettingsKey)
            }
        }
        if (deepLinkRoute != null) onDeepLinkConsumed()
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                TOP_LEVEL_ROUTES.forEach { (route, icon) ->
                    val isSelected = route == topLevelBackStack.topLevelKey
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = dropUnlessResumed { topLevelBackStack.addTopLevel(route) },
                        icon = { Icon(imageVector = icon, contentDescription = null) },
                        label = { Text(labelFor(route)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavDisplay(
            backStack = topLevelBackStack.backStack,
            onBack = { topLevelBackStack.removeLast() },
            entryProvider =
                entryProvider {
                    entry<HomeKey> { HomeScreen(nav) }
                    entry<WalletKey> { WalletScreen(nav) }
                    entry<AirdropKey> { AirdropScreen(nav) }
                    entry<StatsKey> { StatsScreen(nav) }
                    entry<AiKey> { AiChatScreen(nav) }
                    entry<GuideKey> { GuideScreen(nav) }
                    entry<SettingsKey> { SettingsScreen(nav) }
                    entry<CreateWalletKey> { CreateWalletScreen(nav) }
                    entry<ImportWalletKey> { ImportWalletScreen(nav) }
                    entry<AccountDetailKey> { key -> AccountDetailScreen(nav, key.accountId) }
                },
            // innerPadding is consumed here so screens never overlap the top status bar
            // or the bottom system gesture/nav bar (edge-to-edge requirement).
            modifier = Modifier.padding(innerPadding),
        )
    }
}

private fun labelFor(route: Any): String =
    when (route) {
        HomeKey -> "Home"
        WalletKey -> "Wallet"
        AirdropKey -> "Airdrop"
        StatsKey -> "Stats"
        AiKey -> "AI"
        else -> ""
    }
