package com.secretarrow.fl.feature.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.nav.Nav

/**
 * Import wallet: recovery phrase verified live via the core, optional account
 * name, then navigation to the freshly imported account detail.
 */
@Composable
fun ImportWalletScreen(nav: Nav) {
    val viewModel: ImportWalletViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Navigate to the freshly imported account (screen-driven navigation).
    LaunchedEffect(state.importedAccount?.id) {
        state.importedAccount?.let { nav.openAccount(it.id) }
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
            text = "Import wallet",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Restore a FLOP testnet wallet with your 12- or 24-word recovery phrase.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.mnemonic,
            onValueChange = viewModel::onMnemonicChange,
            label = { Text(text = "Recovery phrase (12 or 24 words)") },
            isError = state.valid == false,
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        when (state.valid) {
            false ->
                InlineBanner(
                    text = "This recovery phrase is not valid. Check every word.",
                    severity = BannerSeverity.Error,
                )
            true ->
                if (!state.importing) {
                    InlineBanner(text = "Phrase verified — ready to import.", severity = BannerSeverity.Success)
                }
            null -> Unit
        }
        if (state.checking && !state.importing) {
            InlineBanner(text = "Checking your phrase…", severity = BannerSeverity.Info)
        }
        OutlinedTextField(
            value = state.name,
            onValueChange = viewModel::onNameChange,
            label = { Text(text = "Account name (optional)") },
            placeholder = { Text(text = "Imported wallet") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val error = state.error
        if (error != null) {
            InlineBanner(
                text = error,
                severity = BannerSeverity.Error,
                action = { FlTextButton(text = "Dismiss", onClick = viewModel::dismissError) },
            )
        }
        FlButton(
            text = if (state.importing) "Importing…" else "Import wallet",
            onClick = viewModel::import,
            enabled = state.valid == true && !state.importing,
            modifier = Modifier.fillMaxWidth(),
        )
        InlineBanner(
            text =
                "Only import phrases you own. The FLOP team will never ask you to share your " +
                    "recovery phrase or import it into a device you do not control.",
            severity = BannerSeverity.Info,
        )
    }
}
