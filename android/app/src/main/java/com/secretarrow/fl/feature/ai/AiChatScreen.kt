package com.secretarrow.fl.feature.ai

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddChat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.secretarrow.fl.core.data.model.AiRole
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.designsystem.BannerSeverity
import com.secretarrow.fl.core.designsystem.EmptyState
import com.secretarrow.fl.core.designsystem.FlButton
import com.secretarrow.fl.core.designsystem.FlTextButton
import com.secretarrow.fl.core.designsystem.InlineBanner
import com.secretarrow.fl.core.designsystem.LocalFlExtraColors
import com.secretarrow.fl.nav.Nav
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** FL Assistant chat: the AI coach for the FLOP genesis airdrop. */
@Composable
fun AiChatScreen(nav: Nav) {
    val viewModel: AiChatViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    if (!state.providerReady) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
        ) {
            EmptyState(
                title = "No AI provider configured",
                body =
                    state.connectionWarning
                        ?: "FL Assistant needs an OpenAI-compatible provider — OpenRouter, NVIDIA NIM or a " +
                        "custom base URL. Add one in Settings to start chatting.",
                action = { FlButton(text = "Open settings", onClick = nav::openSettings) },
            )
        }
        return
    }

    var input by remember { mutableStateOf("") }
    var sessionsOpen by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.sending) {
        val target = state.messages.size + if (state.sending) 1 else 0
        if (target > 0) {
            listState.animateScrollToItem(target - 1)
        }
    }

    val submit: () -> Unit = {
        val text = input.trim()
        if (text.isNotEmpty() && !state.sending) {
            viewModel.send(text)
            input = ""
        }
    }

    // Root padding: the input row stays above the IME; the nav Scaffold in FlRoot
    // already consumes top/bottom system bar insets.
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .imePadding(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                IconButton(onClick = { sessionsOpen = true }) {
                    Icon(Icons.Default.History, contentDescription = "Chat history")
                }
                SessionMenu(
                    expanded = sessionsOpen,
                    onDismiss = { sessionsOpen = false },
                    sessions = state.sessions,
                    activeSessionId = state.activeSessionId,
                    onSelect = {
                        viewModel.selectSession(it)
                        sessionsOpen = false
                    },
                    onDelete = { viewModel.deleteSession(it) },
                )
            }
            Column(Modifier.weight(1f)) {
                Text("FL Assistant", style = MaterialTheme.typography.titleLarge)
                state.contextSummary?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = viewModel::newSession) {
                Icon(Icons.Default.AddChat, contentDescription = "New chat")
            }
        }
        if (state.availableModels.isNotEmpty()) {
            Box(Modifier.padding(start = 12.dp)) {
                FlTextButton(
                    text = "Model: ${state.selectedModel ?: "not set"}",
                    onClick = { modelsOpen = true },
                )
                DropdownMenu(expanded = modelsOpen, onDismissRequest = { modelsOpen = false }) {
                    state.availableModels.forEach { model ->
                        DropdownMenuItem(
                            text = { Text(model) },
                            onClick = {
                                viewModel.selectModel(model)
                                modelsOpen = false
                            },
                        )
                    }
                }
            }
        }
        state.connectionWarning?.let {
            InlineBanner(
                text = it,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                severity = BannerSeverity.Warning,
            )
        }
        state.error?.let {
            InlineBanner(
                text = it,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                severity = BannerSeverity.Error,
            )
        }
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.messages.isEmpty() && !state.sending) {
                item {
                    AssistantBubble(
                        "Hi! I'm FL Assistant. Ask me anything about the FLOP genesis airdrop — tasks, " +
                            "the faucet, miners or staying safe from scams.",
                    )
                }
            }
            items(state.messages) { message ->
                if (message.role == AiRole.User) {
                    UserBubble(message.content)
                } else {
                    AssistantBubble(message.content)
                }
            }
            if (state.sending) {
                item { ThinkingBubble() }
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask about the airdrop…") },
                maxLines = 4,
                enabled = !state.sending,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
            )
            IconButton(
                onClick = submit,
                enabled = input.isNotBlank() && !state.sending,
                modifier = Modifier.padding(start = 4.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message")
            }
        }
    }
}

@Composable
private fun SessionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    sessions: List<ChatSession>,
    activeSessionId: String?,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (sessions.isEmpty()) {
            DropdownMenuItem(
                text = { Text("No previous chats") },
                onClick = onDismiss,
                enabled = false,
            )
        } else {
            sessions.forEach { session ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                session.title.ifBlank { "Untitled chat" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                formatDate(session.createdAt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = { onDelete(session.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete chat")
                        }
                    },
                    onClick = { onSelect(session.id) },
                )
            }
        }
    }
}

@Composable
private fun UserBubble(
    content: String,
    modifier: Modifier = Modifier,
) {
    val extra = LocalFlExtraColors.current
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 300.dp)
                    .background(
                        Brush.horizontalGradient(listOf(extra.gradientStart, extra.gradientEnd)),
                        RoundedCornerShape(16.dp),
                    ).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            RenderContent(content = content, color = Color.White)
        }
    }
}

@Composable
private fun AssistantBubble(
    content: String,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 300.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            RenderContent(content = content, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Plain text with ```-fenced code blocks rendered in monospace. */
@Composable
private fun RenderContent(
    content: String,
    color: Color,
) {
    content.split("```").forEachIndexed { index, segment ->
        val code = index % 2 == 1
        val text = segment.trim()
        if (text.isEmpty()) return@forEachIndexed
        if (code) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = color,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .padding(8.dp),
            )
        } else {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
        }
    }
}

@Composable
private fun ThinkingBubble(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "thinking")
    val dot1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(350), RepeatMode.Reverse, StartOffset(0)),
        label = "dot1",
    )
    val dot2 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(350), RepeatMode.Reverse, StartOffset(120)),
        label = "dot2",
    )
    val dot3 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(350), RepeatMode.Reverse, StartOffset(240)),
        label = "dot3",
    )
    Row(
        modifier =
            modifier
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        listOf(dot1, dot2, dot3).forEach { alpha ->
            Box(
                Modifier
                    .size(7.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), CircleShape),
            )
        }
    }
}

private fun formatDate(epochMs: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(epochMs))
