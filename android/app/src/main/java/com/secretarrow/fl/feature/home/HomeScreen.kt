package com.secretarrow.fl.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.designsystem.AddressChip
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.ErrorState
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlOutlinedButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LoadingState
import com.secretarrow.fl.core.designsystem.LocalFlExtraColors
import com.secretarrow.fl.core.designsystem.MonoFamily
import com.secretarrow.fl.core.designsystem.ProgressRing
import com.secretarrow.fl.core.designsystem.StatCard
import com.secretarrow.fl.core.util.Formatters
import com.secretarrow.fl.core.util.copyToClipboard
import com.secretarrow.fl.nav.Nav
import kotlinx.coroutines.delay

private const val DEFAULT_FAUCET_URL = "https://faucet.flop.network"

/**
 * Home dashboard. The nav-level Scaffold already consumes window insets and
 * applies its innerPadding to NavDisplay, so this screen only adds ordinary
 * spacing (16.dp horizontal) — no second layer of system-bar padding.
 */
@Composable
fun HomeScreen(nav: Nav) {
    val viewModel: HomeViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    when (val s = state) {
        HomeUiState.Loading -> LoadingState(label = "Loading your FL dashboard…")
        is HomeUiState.Error -> ErrorState(message = s.message, onRetry = { viewModel.refresh() })
        is HomeUiState.Content ->
            HomeContent(
                state = s,
                nav = nav,
                onRefresh = viewModel::refresh,
            )
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState.Content,
    nav: Nav,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (copied) {
            item(key = "copied-banner", contentType = "banner") {
                InlineBanner(text = "Address copied to clipboard.", severity = BannerSeverity.Success)
            }
        }
        if (!state.firstRunDone) {
            item(key = "first-run-banner", contentType = "banner") {
                InlineBanner(
                    text = "New to FLOP? Start with the official airdrop guide.",
                    severity = BannerSeverity.Info,
                    action = { FlTextButton(text = "Open guide", onClick = { nav.openGuide() }) },
                )
            }
        }
        if (state.offline) {
            item(key = "offline-banner", contentType = "banner") {
                InlineBanner(
                    text = "Offline — faucet status and network stats may be out of date.",
                    severity = BannerSeverity.Warning,
                    action = { FlTextButton(text = "Retry", onClick = onRefresh) },
                )
            }
        }
        item(key = "hero", contentType = "hero") {
            HeroCard(
                state = state,
                nav = nav,
                onRefresh = onRefresh,
                onCopyAddress = { address ->
                    copied = true
                    copyToClipboard(context, address)
                },
            )
        }
        item(key = "tasks", contentType = "tasks") {
            TasksCard(state = state, onOpen = { nav.openAirdrop() })
        }
        item(key = "stats", contentType = "stats") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(
                    label = "Head block",
                    value = state.headBlock?.toString() ?: "—",
                    supporting = "testnet.flopscan.io",
                    modifier = Modifier.weight(1f),
                )
                StatCard(
                    label = "Snapshot in",
                    value = "${state.snapshotDaysLeft}d",
                    supporting = "~28 Feb 2027",
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item(key = "snapshot", contentType = "snapshot") {
            SnapshotCard(state = state)
        }
        item(key = "faucet", contentType = "faucet") {
            FaucetCard(state = state, onOpen = { url -> nav.openExternal(url) })
        }
        item(key = "quick-actions", contentType = "actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlButton(
                    text = "Open guide",
                    onClick = { nav.openGuide() },
                    modifier = Modifier.weight(1f),
                )
                FlOutlinedButton(
                    text = "Ask AI",
                    onClick = { nav.openAi() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun HeroCard(
    state: HomeUiState.Content,
    nav: Nav,
    onRefresh: () -> Unit,
    onCopyAddress: (String) -> Unit,
) {
    val extra = LocalFlExtraColors.current
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    brush =
                        Brush.linearGradient(
                            colors =
                                listOf(
                                    extra.gradientStart.copy(alpha = 0.22f),
                                    extra.gradientEnd.copy(alpha = 0.10f),
                                ),
                        ),
                    shape = RoundedCornerShape(22.dp),
                ).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp))
                .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "ACTIVE ACCOUNT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (state.refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh balance and faucet status",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val account = state.account
            if (account == null) {
                Text(
                    text = "No wallet yet",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Create or import a testnet wallet to join the FLOP genesis airdrop.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlButton(text = "Create wallet", onClick = { nav.openCreateWallet() })
                    FlOutlinedButton(text = "Import wallet", onClick = { nav.openImportWallet() })
                }
            } else {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AddressChip(address = account.address, onCopy = onCopyAddress)
                val balance = account.balance
                Text(
                    text =
                        if (balance != null) {
                            "${Formatters.formatFlop(balance.freeFlop)} FLOP"
                        } else {
                            "Balance not synced yet"
                        },
                    style = MaterialTheme.typography.headlineLarge.copy(fontFamily = MonoFamily),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun TasksCard(
    state: HomeUiState.Content,
    onOpen: () -> Unit,
) {
    val fraction = if (state.tasksTotal == 0) 0f else state.tasksDone.toFloat() / state.tasksTotal
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .clickable(onClick = onOpen)
                .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            ProgressRing(fraction = fraction, modifier = Modifier.size(64.dp))
            Text(
                text = "${state.tasksDone}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Airdrop tasks",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "${state.tasksDone} of ${state.tasksTotal} done",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SnapshotCard(state: HomeUiState.Content) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Genesis snapshot",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text =
                "The airdrop snapshot is expected around late February 2027, with genesis in Q1 2027. " +
                    "Finish every task and keep your wallet active before the window closes.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "${state.snapshotDaysLeft}",
                style = MaterialTheme.typography.headlineLarge.copy(fontFamily = MonoFamily),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "days left",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Text(
            text =
                "Countdown: " +
                    Formatters.formatCountdown(Formatters.snapshotTargetEpochMs - Formatters.epochOfNow()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FaucetCard(
    state: HomeUiState.Content,
    onOpen: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Faucet",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            val faucet = state.faucet
            if (faucet != null) {
                Text(
                    text = faucet.status,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        val faucet = state.faucet
        if (faucet != null) {
            Text(
                text =
                    "Daily cap: ${Formatters.formatFlop(faucet.dailyCapUsedFlop)} / " +
                        "${Formatters.formatFlop(faucet.dailyCapLimitFlop)} FLOP",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = state.faucetSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Cooldown: ${formatCooldown(faucet.cooldownSeconds)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text =
                    "Testnet FLOP from the official faucet: spend at least 0.5 FLOP on real " +
                        "inference to unlock 10 FLOP refills (10 FLOP per 24 hours).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlOutlinedButton(
            text = "Open faucet",
            onClick = { onOpen(state.faucet?.faucetUrl ?: DEFAULT_FAUCET_URL) },
        )
    }
}

private fun formatCooldown(seconds: Long): String =
    when {
        seconds >= 86_400L -> "${seconds / 86_400L}d"
        seconds >= 3_600L -> "${seconds / 3_600L}h"
        seconds >= 60L -> "${seconds / 60L}m"
        else -> "${seconds}s"
    }
