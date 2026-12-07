package com.secretarrow.fl.feature.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.designsystem.AddressChip
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.EmptyState
import com.secretarrow.fl.core.designsystem.ErrorState
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlOutlinedButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LoadingState
import com.secretarrow.fl.core.designsystem.MonoFamily
import com.secretarrow.fl.core.designsystem.SectionHeader
import com.secretarrow.fl.core.util.Formatters
import com.secretarrow.fl.core.util.copyToClipboard
import com.secretarrow.fl.nav.Nav
import kotlinx.coroutines.delay

private const val DEFAULT_FAUCET_URL = "https://faucet.flop.network"

/** Wallet tab: faucet card + account list. Insets are consumed by the nav Scaffold. */
@Composable
fun WalletScreen(nav: Nav) {
    val viewModel: WalletViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    when (val s = state) {
        WalletUiState.Loading -> LoadingState(label = "Loading your wallets…")
        is WalletUiState.Error -> ErrorState(message = s.message, onRetry = { viewModel.refresh() })
        is WalletUiState.Content ->
            WalletContent(
                state = s,
                nav = nav,
                onRefresh = viewModel::refresh,
                onClaim = viewModel::faucetClaim,
                onDismissClaim = viewModel::dismissClaim,
                onSetActive = viewModel::setActive,
            )
    }
}

@Composable
private fun WalletContent(
    state: WalletUiState.Content,
    nav: Nav,
    onRefresh: () -> Unit,
    onClaim: () -> Unit,
    onDismissClaim: () -> Unit,
    onSetActive: (String) -> Unit,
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
        when (val claim = state.claim) {
            ClaimUi.Idle -> Unit
            ClaimUi.Claiming ->
                item(key = "claim-claiming", contentType = "banner") {
                    InlineBanner(text = "Claiming from the faucet…", severity = BannerSeverity.Info)
                }
            is ClaimUi.NeedsWeb ->
                item(key = "claim-needs-web", contentType = "banner") {
                    InlineBanner(
                        text = claim.message,
                        severity = BannerSeverity.Warning,
                        action = {
                            FlTextButton(text = "Open web faucet", onClick = { nav.openExternal(claim.url) })
                        },
                    )
                }
            is ClaimUi.Granted ->
                item(key = "claim-granted", contentType = "banner") {
                    InlineBanner(
                        text =
                            if (claim.amountFlop.isBlank()) {
                                "Faucet claim processed. Balance updated."
                            } else {
                                "Claimed ${Formatters.formatFlop(claim.amountFlop)} FLOP. Balance updated."
                            },
                        severity = BannerSeverity.Success,
                        action = { FlTextButton(text = "Dismiss", onClick = onDismissClaim) },
                    )
                }
            is ClaimUi.Failed ->
                item(key = "claim-failed", contentType = "banner") {
                    InlineBanner(
                        text = claim.message,
                        severity = BannerSeverity.Error,
                        action = { FlTextButton(text = "Retry", onClick = onClaim) },
                    )
                }
        }
        if (state.offline) {
            item(key = "offline-banner", contentType = "banner") {
                InlineBanner(
                    text = "Offline — balances and faucet status may be stale.",
                    severity = BannerSeverity.Warning,
                    action = { FlTextButton(text = "Retry", onClick = onRefresh) },
                )
            }
        }
        item(key = "header", contentType = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Wallet",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                if (state.refreshing) {
                    Text(
                        text = "Syncing…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item(key = "actions", contentType = "actions") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FlOutlinedButton(
                    text = "Create wallet",
                    onClick = { nav.openCreateWallet() },
                    modifier = Modifier.weight(1f),
                )
                FlOutlinedButton(
                    text = "Import wallet",
                    onClick = { nav.openImportWallet() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item(key = "faucet", contentType = "faucet") {
            FaucetCard(
                state = state,
                hasAccount = state.accounts.isNotEmpty(),
                onClaim = onClaim,
                onOpenFaucet = { nav.openExternal(state.faucet?.faucetUrl ?: DEFAULT_FAUCET_URL) },
            )
        }
        if (state.accounts.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                EmptyState(
                    title = "No wallets yet",
                    body = "Create a dedicated FLOP testnet wallet or import one with your recovery phrase.",
                    action = {
                        FlButton(text = "Create wallet", onClick = { nav.openCreateWallet() })
                    },
                )
            }
        } else {
            item(key = "accounts-header", contentType = "header") {
                SectionHeader(
                    title = "Accounts",
                    subtitle = "Tap the check to set the active wallet",
                    trailing = {
                        Text(
                            text = "${state.accounts.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
            items(
                items = state.accounts,
                key = { it.id },
                contentType = { "account" },
            ) { account ->
                AccountCard(
                    account = account,
                    isActive = account.id == state.activeAccountId,
                    onOpen = { nav.openAccount(account.id) },
                    onSetActive = { onSetActive(account.id) },
                    onCopy = { address ->
                        copied = true
                        copyToClipboard(context, address)
                    },
                )
            }
        }
    }
}

@Composable
private fun FaucetCard(
    state: WalletUiState.Content,
    hasAccount: Boolean,
    onClaim: () -> Unit,
    onOpenFaucet: () -> Unit,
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
        } else {
            Text(
                text =
                    "Testnet FLOP from the official faucet: spend at least 0.5 FLOP on real " +
                        "inference to unlock 10 FLOP refills (10 FLOP per 24 hours).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FlButton(
                text = "Claim from faucet",
                onClick = onClaim,
                enabled = hasAccount,
                modifier = Modifier.weight(1f),
            )
            FlOutlinedButton(
                text = "Open web faucet",
                onClick = onOpenFaucet,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AccountCard(
    account: WalletAccount,
    isActive: Boolean,
    onOpen: () -> Unit,
    onSetActive: () -> Unit,
    onCopy: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .clickable(onClick = onOpen)
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AddressChip(address = account.address, onCopy = onCopy)
            }
            IconButton(onClick = onSetActive) {
                if (isActive) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Active wallet",
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.RadioButtonUnchecked,
                        contentDescription = "Set as active wallet",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BalanceCell(
                label = "Free FLOP",
                value = Formatters.formatFlop(account.balance?.freeFlop ?: "0"),
                modifier = Modifier.weight(1f),
            )
            BalanceCell(
                label = "Reserved FLOP",
                value = Formatters.formatFlop(account.balance?.reservedFlop ?: "0"),
                modifier = Modifier.weight(1f),
            )
            BalanceCell(
                label = "Nonce",
                value = (account.balance?.nonce ?: 0L).toString(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BalanceCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFamily),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
