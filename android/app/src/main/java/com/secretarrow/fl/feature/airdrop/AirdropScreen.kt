package com.secretarrow.fl.feature.airdrop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskDifficulty
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.EmptyState
import com.secretarrow.fl.core.designsystem.ErrorState
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LoadingState
import com.secretarrow.fl.core.designsystem.LocalFlExtraColors
import com.secretarrow.fl.core.designsystem.ProgressRing
import com.secretarrow.fl.core.designsystem.SectionHeader
import com.secretarrow.fl.nav.Nav

/** Airdrop checklist: progress header, filter chips, task cards, rules and CTA. */
@Composable
fun AirdropScreen(nav: Nav) {
    val viewModel: AirdropViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    when (val s = state) {
        AirdropUiState.Loading -> LoadingState(label = "Loading airdrop tasks…")
        is AirdropUiState.Error -> ErrorState(message = s.message, onRetry = viewModel::retry)
        is AirdropUiState.Content ->
            AirdropContent(
                state = s,
                nav = nav,
                onFilter = viewModel::setFilter,
                onToggle = viewModel::toggleTask,
            )
    }
}

@Composable
private fun AirdropContent(
    state: AirdropUiState.Content,
    nav: Nav,
    onFilter: (TaskCategory?) -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    LazyColumn(
        modifier =
            Modifier
                .fillMaxSize()
                .testTag("airdrop_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "progress", contentType = "progress") {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    val fraction = if (state.totalCount == 0) 0f else state.doneCount.toFloat() / state.totalCount
                    ProgressRing(fraction = fraction, modifier = Modifier.size(64.dp))
                    Text(
                        text = "${state.doneCount}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Airdrop progress",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${state.doneCount} of ${state.totalCount} tasks done",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (!state.hasWallet) {
            item(key = "no-wallet", contentType = "banner") {
                InlineBanner(
                    text = "Create a testnet wallet to start completing tasks.",
                    severity = BannerSeverity.Info,
                    action = { FlTextButton(text = "Create wallet", onClick = { nav.openCreateWallet() }) },
                )
            }
        }
        item(key = "filters", contentType = "filters") {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.selectedFilter == null,
                    onClick = { onFilter(null) },
                    label = { Text(text = "All") },
                )
                TaskCategory.entries.forEach { category ->
                    FilterChip(
                        selected = state.selectedFilter == category,
                        onClick = { onFilter(category) },
                        label = { Text(text = category.name) },
                    )
                }
            }
        }
        if (state.sections.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                EmptyState(
                    title = "No tasks here",
                    body = "Switch filters or check back later — new tasks are added as the airdrop evolves.",
                )
            }
        }
        state.sections.forEach { section ->
            item(key = "header_${section.category.name}", contentType = "section-header") {
                SectionHeader(
                    title = section.category.name,
                    subtitle = "${section.items.count { it.done }} of ${section.items.size} done",
                )
            }
            items(
                items = section.items,
                key = { it.task.id },
                contentType = { "task" },
            ) { item ->
                TaskCard(
                    item = item,
                    onToggle = { done -> onToggle(item.task.id, done) },
                    nav = nav,
                )
            }
        }
        item(key = "rules", contentType = "rules") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(
                    title = "Rules & anti-abuse",
                    subtitle = "Breaking any rule disqualifies the allocation",
                )
                state.rules.forEach { rule ->
                    InlineBanner(text = rule, severity = BannerSeverity.Warning)
                }
            }
        }
        item(key = "cta", contentType = "cta") {
            FlButton(
                text = "Open full guide",
                onClick = { nav.openGuide() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TaskCard(
    item: AirdropTaskItem,
    onToggle: (Boolean) -> Unit,
    nav: Nav,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = item.done,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("task_done_${item.task.id}"),
            )
            Column(
                modifier = Modifier.padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.task.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = item.task.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val detail = item.task.detail
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DifficultyBadge(difficulty = item.task.difficulty)
            Text(
                text = "",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
            )
            item.task.links.forEach { link ->
                FlTextButton(text = link.label, onClick = { nav.openExternal(link.url) })
            }
        }
    }
}

@Composable
private fun DifficultyBadge(difficulty: TaskDifficulty) {
    val extra = LocalFlExtraColors.current
    val color =
        when (difficulty) {
            TaskDifficulty.Easy -> MaterialTheme.colorScheme.tertiary
            TaskDifficulty.Medium -> extra.warning
            TaskDifficulty.Hard -> MaterialTheme.colorScheme.error
        }
    Text(
        text = difficulty.name,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier =
            Modifier
                .background(color.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
