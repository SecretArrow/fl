package com.secretarrow.fl.feature.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.secretarrow.fl.core.designsystem.QrCode
import com.secretarrow.fl.core.designsystem.SectionHeader
import com.secretarrow.fl.core.designsystem.StatCard
import com.secretarrow.fl.core.util.Formatters
import com.secretarrow.fl.core.util.copyToClipboard
import com.secretarrow.fl.nav.Nav
import kotlinx.coroutines.delay

private const val EXPLORER_URL = "https://testnet.flopscan.io"

/**
 * Account detail: identity + QR, balance stats, hold-to-reveal recovery phrase
 * and an inline (never-dialog) delete confirmation.
 */
@Composable
fun AccountDetailScreen(
    nav: Nav,
    accountId: String,
) {
    val viewModel: AccountDetailViewModel = hiltViewModel()
    LaunchedEffect(accountId) { viewModel.setAccountId(accountId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    when (val s = state) {
        AccountDetailUiState.Loading -> LoadingState(label = "Loading account…")
        is AccountDetailUiState.Error -> ErrorState(message = s.message, onRetry = viewModel::retry)
        AccountDetailUiState.NotFound ->
            EmptyState(
                title = "Account not found",
                body = "This wallet is not on this device anymore. Create a new one or import your recovery phrase.",
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlButton(text = "Create wallet", onClick = { nav.openCreateWallet() })
                        FlTextButton(text = "Import wallet", onClick = { nav.openImportWallet() })
                    }
                },
            )
        is AccountDetailUiState.Content ->
            AccountDetailContent(
                state = s,
                nav = nav,
                viewModel = viewModel,
            )
    }
}

@Composable
private fun AccountDetailContent(
    state: AccountDetailUiState.Content,
    nav: Nav,
    viewModel: AccountDetailViewModel,
) {
    val context = LocalContext.current
    val account = state.account
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = account.name,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            if (state.isActive) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        text = "Active",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
        if (!state.isActive) {
            FlOutlinedButton(text = "Set as active wallet", onClick = viewModel::setActive)
        }
        if (copied) {
            InlineBanner(text = "Address copied to clipboard.", severity = BannerSeverity.Success)
        }
        val error = state.error
        if (error != null) {
            InlineBanner(text = error, severity = BannerSeverity.Error)
        }

        // Identity + QR
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = account.address,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AddressChip(
                    address = account.address,
                    onCopy = { address ->
                        copied = true
                        copyToClipboard(context, address)
                    },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlTextButton(text = "Copy address", onClick = {
                    copied = true
                    copyToClipboard(context, account.address)
                })
                FlTextButton(text = "View on explorer", onClick = { nav.openExternal(EXPLORER_URL) })
            }
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QrCode(data = account.address, sizeDp = 180)
            }
        }

        // Balance stats
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(
                label = "Free FLOP",
                value = Formatters.formatFlop(account.balance?.freeFlop ?: "0"),
                modifier = Modifier.weight(1f),
            )
            StatCard(
                label = "Reserved FLOP",
                value = Formatters.formatFlop(account.balance?.reservedFlop ?: "0"),
                modifier = Modifier.weight(1f),
            )
            StatCard(
                label = "Nonce",
                value = (account.balance?.nonce ?: 0L).toString(),
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.refreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.height(20.dp),
                    strokeWidth = 2.dp,
                )
            }
            FlOutlinedButton(
                text = "Refresh balance",
                onClick = viewModel::refreshBalance,
                enabled = !state.refreshing,
                modifier = Modifier.weight(1f),
            )
        }

        // Recovery phrase (hold to reveal)
        SectionHeader(title = "Recovery phrase", subtitle = "Encrypted on this device")
        InlineBanner(
            text =
                "Never share your recovery phrase. The FLOP team will never ask for it. " +
                    "Anyone holding it controls your wallet.",
            severity = BannerSeverity.Warning,
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                viewModel.onSeedHoldStarted()
                                try {
                                    awaitRelease()
                                } finally {
                                    viewModel.onSeedHoldEnded()
                                }
                            },
                        )
                    },
            contentAlignment = Alignment.Center,
        ) {
            val seed = state.seed
            if (state.seedVisible && seed != null) {
                Text(
                    text = seed,
                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFamily),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Hold to reveal recovery phrase",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Keep holding while you read it — it hides when you let go.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Delete (inline confirmation card, never a dialog)
        SectionHeader(title = "Danger zone", subtitle = "Removes the wallet from this device")
        if (!state.confirmDelete) {
            FlTextButton(text = "Delete account", onClick = viewModel::requestDelete)
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text =
                        "Delete \"${account.name}\" from this device? On-chain funds stay on the " +
                            "network, but you can only access them again with the recovery phrase.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = viewModel::cancelDelete) {
                        Text(text = "Cancel")
                    }
                    OutlinedButton(
                        onClick = viewModel::delete,
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                    ) {
                        Text(text = "Delete permanently")
                    }
                }
            }
        }
    }
}
