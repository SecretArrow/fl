package com.secretarrow.fl.feature.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlOutlinedButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.MonoFamily
import com.secretarrow.fl.core.util.Formatters
import com.secretarrow.fl.core.util.copyToClipboard
import com.secretarrow.fl.nav.Nav
import kotlinx.coroutines.delay

/**
 * Create wallet wizard: choose phrase length -> generate -> reveal + backup ->
 * confirm -> open the account. IME padding is applied before the scroll so the
 * keyboard never covers the fields; system bars are already handled upstream.
 */
@Composable
fun CreateWalletScreen(nav: Nav) {
    val viewModel: CreateWalletViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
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
        Text(
            text = "Create wallet",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        StepIndicator(
            step =
                when {
                    state.savedConfirmed -> 3
                    state.account != null -> 2
                    else -> 1
                },
        )
        val error = state.error
        if (error != null) {
            InlineBanner(
                text = error,
                severity = BannerSeverity.Error,
                action = { FlTextButton(text = "Dismiss", onClick = viewModel::dismissError) },
            )
        }
        if (copied) {
            InlineBanner(text = "Recovery phrase copied to clipboard.", severity = BannerSeverity.Success)
        }

        val account = state.account
        if (account == null) {
            Text(
                text = "Step 1 — Choose your phrase",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.words == 12,
                    onClick = { viewModel.setWords(12) },
                    label = { Text(text = "12 words") },
                )
                FilterChip(
                    selected = state.words == 24,
                    onClick = { viewModel.setWords(24) },
                    label = { Text(text = "24 words") },
                )
            }
            OutlinedTextField(
                value = state.name,
                onValueChange = viewModel::onNameChange,
                label = { Text(text = "Account name (optional)") },
                placeholder = { Text(text = "Account ${state.existingCount + 1}") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlButton(
                text = if (state.creating) "Generating…" else "Generate recovery phrase",
                onClick = viewModel::generate,
                enabled = !state.creating,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (state.savedConfirmed) {
            Text(
                text = "Step 3 — Done",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            InlineBanner(
                text =
                    "Wallet \"${account.name}\" created. Keep the phrase safe — it is the only way " +
                        "to restore this wallet.",
                severity = BannerSeverity.Success,
            )
            Text(
                text = "Address: ${Formatters.shortenAddress(account.address)}",
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlButton(
                text = "Continue to account",
                onClick = { nav.openAccount(account.id) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                text = "Step 2 — Back up your recovery phrase",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            InlineBanner(
                text =
                    "Never share your recovery phrase. The FLOP team will never ask for it. " +
                        "Anyone holding it controls your wallet.",
                severity = BannerSeverity.Warning,
            )
            val mnemonic = state.mnemonic
            if (mnemonic == null) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .clickable(onClick = viewModel::reveal)
                            .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Tap to reveal your ${state.words}-word recovery phrase",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Make sure nobody can see your screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = mnemonic,
                        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFamily),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlOutlinedButton(
                        text = "Copy phrase",
                        onClick = {
                            copied = true
                            copyToClipboard(context, mnemonic)
                        },
                    )
                }
                FlButton(
                    text = "I saved it",
                    onClick = viewModel::confirmSaved,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun StepIndicator(step: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Phrase", "Backup", "Done").forEachIndexed { index, label ->
            val active = index + 1 <= step
            val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Text(
                text = "${index + 1}. $label",
                style = MaterialTheme.typography.labelMedium,
                color = color,
                modifier =
                    Modifier
                        .background(color.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
