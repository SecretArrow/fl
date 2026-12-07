package com.secretarrow.fl.feature.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.ErrorState
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LoadingState
import com.secretarrow.fl.core.designsystem.SectionHeader
import com.secretarrow.fl.core.designsystem.StatCard
import com.secretarrow.fl.nav.Nav
import java.util.Locale

/** Network stats + miner leaderboard (community-sourced, flopmesh). */
@Composable
fun StatsScreen(nav: Nav) {
    val viewModel: StatsViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        val stats = state.stats
        when {
            stats == null && state.loading -> LoadingState(label = "Loading network stats…")
            stats == null ->
                ErrorState(
                    message = state.error ?: "Network stats are unavailable.",
                    onRetry = viewModel::refresh,
                )
            else -> {
                SectionHeader(
                    title = "Network stats",
                    subtitle = updatedLabel(stats),
                    trailing = {
                        IconButton(onClick = viewModel::refresh) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh stats")
                        }
                    },
                )
                state.error?.let { error ->
                    InlineBanner(
                        text = "Couldn't refresh — showing cached data ($error)",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        severity = BannerSeverity.Warning,
                    )
                }
                StatGrid(stats)
                SectionHeader(
                    title = "Miner leaderboard",
                    subtitle = "Top community miners",
                )
                if (state.leaderboard.isEmpty()) {
                    Text(
                        "No miners yet. Check back later.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    state.leaderboard.forEach { miner -> MinerRow(miner) }
                }
                Text(
                    "Community-sourced data (flopmesh)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

private fun updatedLabel(stats: NetworkStats): String = stats.updatedAt?.let { "Updated $it" } ?: "Bundled snapshot (offline)"

@Composable
private fun StatGrid(stats: NetworkStats) {
    val cards =
        buildList {
            add(StatTile("Head block", formatLong(stats.headBlock), Icons.Default.Storage))
            add(StatTile("Ready miners", formatLong(stats.readyMiners.toLong()), Icons.Default.Verified))
            add(StatTile("Fee multiplier", "×" + formatDouble(stats.feeMultiplier), Icons.Default.Speed))
            add(StatTile("Min escrow", stats.minEscrowFlop + " FLOP", Icons.Default.Bolt))
            stats.gpusH100e?.let { add(StatTile("GPUs (H100e)", formatDouble(it), Icons.Default.Memory)) }
            stats.gpuProviders?.let { add(StatTile("GPU providers", formatLong(it.toLong()), Icons.Default.Lan)) }
        }
    cards.chunked(2).forEach { rowCards ->
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            rowCards.forEach { tile ->
                StatCard(label = tile.label, value = tile.value, icon = tile.icon, modifier = Modifier.weight(1f))
            }
            if (rowCards.size == 1) {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

private data class StatTile(
    val label: String,
    val value: String,
    val icon: ImageVector,
)

@Composable
private fun MinerRow(miner: MinerInfo) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                miner.name,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReadyChip(ready = miner.ready)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                miner.model,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${formatLong(miner.latencyMs)} ms",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "${miner.inProgress} in progress",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReadyChip(ready: Boolean) {
    val bg =
        if (ready) {
            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    val fg = if (ready) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        if (ready) "Ready" else "Busy",
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        modifier =
            Modifier
                .background(bg, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

private fun formatLong(value: Long): String = String.format(Locale.US, "%,d", value)

private fun formatDouble(value: Double): String = String.format(Locale.US, "%.2f", value)
