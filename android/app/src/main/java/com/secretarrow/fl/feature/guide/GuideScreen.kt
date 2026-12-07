package com.secretarrow.fl.feature.guide

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.data.model.GuideSection
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.ErrorState
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LoadingState
import com.secretarrow.fl.nav.Nav

/** Bundled FLOP airdrop guide: safety banner + accordion sections with links. */
@Composable
fun GuideScreen(nav: Nav) {
    val viewModel: GuideViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    when {
        state.loading -> LoadingState(label = "Loading guide…")
        state.guide == null ->
            ErrorState(
                message = state.error ?: "The guide is unavailable.",
                onRetry = viewModel::retry,
            )
        else -> {
            val guide = checkNotNull(state.guide)
            var expandedId by remember(guide.updatedAt) {
                mutableStateOf(guide.sections.firstOrNull()?.id)
            }
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 20.dp),
            ) {
                Text(
                    "FLOP field guide",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
                InlineBanner(
                    text =
                        "Never share your seed phrase. There is no official Discord/Telegram. " +
                            "Any 'FLOP' token for sale today is a scam.",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    severity = BannerSeverity.Warning,
                )
                Text(
                    "Bundled ${guide.updatedAt}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                guide.sections.forEach { section ->
                    GuideSectionCard(
                        section = section,
                        expanded = expandedId == section.id,
                        onToggle = {
                            expandedId = if (expandedId == section.id) null else section.id
                        },
                        openLink = nav::openExternal,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideSectionCard(
    section: GuideSection,
    expanded: Boolean,
    onToggle: () -> Unit,
    openLink: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                section.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse section" else "Expand section",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateContentSize()
                    .padding(start = 16.dp, end = 16.dp, bottom = if (expanded) 16.dp else 0.dp),
        ) {
            if (expanded) {
                Text(section.intro, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                section.steps.forEachIndexed { index, step ->
                    Text("${index + 1}. ${step.title}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        step.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    step.links.forEach { link ->
                        FlTextButton(text = link.label, onClick = { openLink(link.url) })
                    }
                    Spacer(Modifier.height(8.dp))
                }
                section.links.forEach { link ->
                    FlTextButton(text = link.label, onClick = { openLink(link.url) })
                }
            }
        }
    }
}
