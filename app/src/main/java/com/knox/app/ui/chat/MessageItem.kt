package com.knox.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.knox.app.data.db.MessageEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxAccordion
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.LoadingRow
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.markdown.IncrementalMarkdownSplitter
import com.knox.app.ui.markdown.MarkdownBlockView
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.markdown.reasoningMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.ThinkingParser
import com.knox.app.util.formatSeconds
import com.knox.app.vm.StreamingSnapshot
import com.knox.app.vm.StreamingState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun UserMessageRow(
    message: ChatRow.User,
    editing: Boolean,
    onCopy: () -> Unit,
    onSelect: () -> Unit,
    onShare: () -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSendEdit: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxBubbleWidth = maxWidth * 0.85f
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (editing) {
                EditBubble(initial = message.content, onCancel = onCancelEdit, onSend = onSendEdit)
            } else {
                Box(
                    Modifier
                        .widthIn(max = maxBubbleWidth)
                        .clip(KnoxTheme.shapes.bubble)
                        .background(colors.userBubble)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    KText(message.content, style = KnoxTheme.typography.body)
                }
                MessageActions(
                    onCopy = onCopy,
                    onSelect = onSelect,
                    onShare = onShare,
                    onEdit = onStartEdit,
                )
            }
        }
    }
}

@Composable
fun AssistantMessageRow(
    message: MessageEntity,
    onCopy: (String) -> Unit,
    onSelect: (String) -> Unit,
    onShare: (String) -> Unit,
    onCopyCode: (String) -> Unit,
) {
    // Apply the same parser at render time so old messages with a literal
    //  thinking block are shown correctly without a database migration.
    val (reasoning, answer) = remember(message.content, message.reasoning) {
        ThinkingParser.splitStored(message.content, message.reasoning)
    }
    Column(Modifier.fillMaxWidth()) {
        if (reasoning.isNotBlank()) {
            ThinkingAccordion(
                reasoning = reasoning,
                thinkingMs = message.thinkingMs,
                thinking = false,
                streaming = false,
                onCopyCode = onCopyCode,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (answer.isNotBlank()) {
            MarkdownText(answer, style = answerMarkdownStyle(), onCopyCode = onCopyCode)
        }
        MessageActions(
            onCopy = { onCopy(answer) },
            onSelect = { onSelect(answer) },
            onShare = { onShare(answer) },
            onEdit = null,
        )
    }
}

@Composable
fun StreamingMessageRow(
    state: StreamingState,
    streamingSnapshot: StateFlow<StreamingSnapshot>,
    onCopyCode: (String) -> Unit,
) {
    // Only the one active streaming row collects the 80 ms snapshot flow.
    val snapshot by streamingSnapshot.collectAsStateWithLifecycle()
    val active = snapshot.takeIf { state.messageId == null || it.messageId == state.messageId }
    val reasoning = active?.reasoning.orEmpty()
    val answer = active?.answer.orEmpty()
    Column(Modifier.fillMaxWidth()) {
        if (reasoning.isNotBlank()) {
            ThinkingAccordion(
                reasoning = reasoning,
                thinkingMs = state.thinkingMs,
                thinking = !state.answerStarted,
                streaming = state.active,
                onCopyCode = onCopyCode,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (answer.isNotBlank()) {
            MarkdownText(
                answer,
                style = answerMarkdownStyle(),
                streaming = true,
                onCopyCode = onCopyCode,
            )
        } else if (reasoning.isBlank()) {
            val loading = state.loadingModel
            when {
                loading != null -> LoadingRow("Loading $loading...")
                state.connecting -> LoadingRow()
            }
        }
    }
}

@Composable
fun ThinkingAccordion(
    reasoning: String,
    thinkingMs: Long?,
    thinking: Boolean,
    streaming: Boolean,
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    var expanded by remember { mutableStateOf(thinking) }
    var userToggled by remember { mutableStateOf(false) }

    LaunchedEffect(thinking) {
        if (!userToggled) expanded = thinking
    }

    KnoxAccordion(
        expanded = expanded,
        onToggle = {
            userToggled = true
            expanded = !expanded
        },
        header = {
            KnoxIcon(Icons.Outlined.Psychology, null, Modifier.size(18.dp), colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            if (thinking) {
                ShimmerText("Thinking...", style = KnoxTheme.typography.secondary)
            } else {
                KText(
                    "Thought for ${formatSeconds(thinkingMs ?: 0L)}",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                )
            }
        },
    ) {
        ThinkingViewer(
            reasoning = reasoning,
            streaming = streaming,
            onCopyCode = onCopyCode,
        )
    }
}

private const val THINKING_ANCHOR_KEY = "thinking-anchor"

/**
 * Bounded viewer for the reasoning body. It uses the same block splitter and
 * block-text LRU renderer as the answer, a trailing anchor item, and the bash
 * console's follow logic so streaming reasoning stays at its end until the user
 * drags away.
 */
@Composable
private fun ThinkingViewer(
    reasoning: String,
    streaming: Boolean,
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val splitter = remember { IncrementalMarkdownSplitter() }
    val blocks = remember(reasoning) {
        if (reasoning.isEmpty()) emptyList() else splitter.update(reasoning)
    }
    val style = reasoningMarkdownStyle()
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.4f)
        .coerceIn(160.dp, 300.dp)
    val density = LocalDensity.current
    val thresholdPx = with(density) { 24.dp.toPx() }
    val spacingPx = with(density) { 10.dp.toPx() }
    val anchorPx = with(density) { 1.dp.toPx() }
    var follow by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> dragging = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> dragging = false
            }
        }
    }

    LaunchedEffect(listState, streaming, dragging) {
        snapshotFlow { listState.distanceFromBottomPx(spacingPx, anchorPx) }
            .collect { distance ->
                if (distance <= thresholdPx) {
                    follow = true
                } else if (dragging) {
                    follow = false
                }
            }
    }

    LaunchedEffect(listState, streaming, follow) {
        if (!streaming || !follow) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastReal = info.visibleItemsInfo.lastOrNull { it.key != THINKING_ANCHOR_KEY }
            info.totalItemsCount to (lastReal?.size ?: 0)
        }.distinctUntilChanged().collect {
            if (follow && !dragging && !listState.isScrollInProgress) {
                val count = listState.layoutInfo.totalItemsCount
                if (count > 0) listState.scrollToItem(count - 1)
            }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .drawBehind {
                drawRect(
                    color = colors.border,
                    topLeft = Offset(0f, 0f),
                    size = Size(2.dp.toPx(), size.height),
                )
            },
    ) {
        Box(Modifier.fillMaxWidth().padding(start = 14.dp)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    count = blocks.size,
                    key = { it },
                    contentType = { 0 },
                ) { index ->
                    MarkdownBlockView(blocks[index], style, onCopyCode)
                }
                item(key = THINKING_ANCHOR_KEY, contentType = 1) {
                    Spacer(Modifier.fillMaxWidth().height(1.dp))
                }
            }
            if (!follow && streaming) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(32.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF262626))
                        .border(1.dp, Color(0xFF333333), RoundedCornerShape(50))
                        .clickable {
                            follow = true
                            scope.launch {
                                val count = listState.layoutInfo.totalItemsCount
                                if (count > 0) listState.scrollToItem(count - 1)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(
                        Icons.Outlined.ArrowDownward,
                        "Jump to end",
                        Modifier.size(18.dp),
                        Color.White,
                    )
                }
            }
        }
    }
}

private fun LazyListState.distanceFromBottomPx(spacingPx: Float, anchorPx: Float): Float {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return 0f
    val lastReal = info.visibleItemsInfo.lastOrNull { it.key != THINKING_ANCHOR_KEY }
        ?: return Float.MAX_VALUE
    val anchor = info.visibleItemsInfo.lastOrNull { it.key == THINKING_ANCHOR_KEY }
    val contentEnd = lastReal.offset + lastReal.size + spacingPx + (anchor?.size?.toFloat() ?: anchorPx)
    val viewportEnd = info.viewportEndOffset - info.afterContentPadding
    return (viewportEnd - contentEnd).coerceAtLeast(0f)
}

@Composable
private fun EditBubble(initial: String, onCancel: () -> Unit, onSend: (String) -> Unit) {
    val colors = KnoxTheme.colors
    var text by remember { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(KnoxTheme.shapes.bubble)
                .background(colors.userBubble)
                .border(1.dp, colors.accent, KnoxTheme.shapes.bubble)
                .padding(12.dp),
        ) {
            Box {
                if (text.isEmpty()) {
                    KText("Message", color = colors.textSecondary, style = KnoxTheme.typography.body)
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    maxLines = 10,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxButton("Cancel", onCancel, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton("Send", onClick = { onSend(text.trim()) }, enabled = text.isNotBlank())
        }
    }
}

@Composable
internal fun MessageActions(
    onCopy: () -> Unit,
    onSelect: () -> Unit,
    onShare: () -> Unit,
    onEdit: (() -> Unit)?,
    onRegenerate: (() -> Unit)? = null,
    showTextActions: Boolean = true,
) {
    Row(
        Modifier.padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showTextActions) {
            ActionIcon(Icons.Outlined.ContentCopy, "Copy", onCopy)
            Spacer(Modifier.width(16.dp))
            ActionIcon(Icons.Outlined.SelectAll, "Select", onSelect)
        }
        if (onRegenerate != null) {
            Spacer(Modifier.width(16.dp))
            ActionIcon(Icons.Outlined.Refresh, "Regenerate", onRegenerate)
        }
        if (onEdit != null) {
            Spacer(Modifier.width(16.dp))
            ActionIcon(Icons.Outlined.Edit, "Edit", onEdit)
        }
        if (showTextActions) {
            Spacer(Modifier.width(16.dp))
            ActionIcon(Icons.Outlined.Share, "Share", onShare)
        }
    }
}

@Composable
private fun ActionIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(50))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(20.dp), colors.textSecondary)
    }
}
