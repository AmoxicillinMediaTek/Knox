package com.knox.app.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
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
import com.knox.app.ui.markdown.MarkdownStyle
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.markdown.reasoningMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.ThinkingParser
import com.knox.app.util.formatSeconds
import com.knox.app.vm.StreamingSnapshot
import com.knox.app.vm.StreamingState
import kotlinx.coroutines.flow.StateFlow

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
    val thinkingState = remember(message.id) { ThinkingAccordionState(initialExpanded = false) }
    Column(Modifier.fillMaxWidth()) {
        if (reasoning.isNotBlank()) {
            ThinkingAccordion(
                state = thinkingState,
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
    thinkingStateFor: (Long, Boolean) -> ThinkingAccordionState,
    onCopyCode: (String) -> Unit,
) {
    // Only the one active streaming row collects the 80 ms snapshot flow.
    val snapshot by streamingSnapshot.collectAsStateWithLifecycle()
    val active = snapshot.takeIf { state.messageId == null || it.messageId == state.messageId }
    val reasoning = active?.reasoning.orEmpty()
    val answer = active?.answer.orEmpty()
    val fallbackThinkingState = remember { ThinkingAccordionState(initialExpanded = !state.answerStarted) }
    val thinkingState = state.messageId
        ?.let { id -> thinkingStateFor(id, !state.answerStarted) }
        ?: fallbackThinkingState
    Column(Modifier.fillMaxWidth()) {
        if (reasoning.isNotBlank()) {
            ThinkingAccordion(
                state = thinkingState,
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

/**
 * Per-message accordion state, shared by the live streaming row and the stored
 * turn row so the open/closed choice survives the switch from streaming to the
 * database row.
 */
class ThinkingAccordionState(initialExpanded: Boolean) {
    var expanded by mutableStateOf(initialExpanded)
    var userToggled by mutableStateOf(false)
    /** True if the body was open on the last streaming frame. */
    var openWhileStreaming by mutableStateOf(false)
}

@Composable
fun ThinkingAccordion(
    state: ThinkingAccordionState,
    reasoning: String,
    thinkingMs: Long?,
    thinking: Boolean,
    streaming: Boolean,
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors

    LaunchedEffect(thinking) {
        if (!state.userToggled) state.expanded = thinking
    }

    // Remember whether the body was open while text was still arriving. The
    // finished viewer is allowed to start at the end only in that case.
    SideEffect {
        if (streaming) state.openWhileStreaming = state.expanded
    }

    KnoxAccordion(
        expanded = state.expanded,
        onToggle = {
            state.userToggled = true
            state.expanded = !state.expanded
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
        val splitter = remember { IncrementalMarkdownSplitter() }
        val blocks = remember(reasoning) {
            if (reasoning.isEmpty()) emptyList() else splitter.update(reasoning)
        }
        ThinkingBody(
            streaming = streaming,
            blocks = blocks,
            startAtEnd = !streaming && state.openWhileStreaming,
            onCopyCode = onCopyCode,
        )
    }
}

private const val THINKING_CHAR_BUDGET = 4_000
private const val THINKING_BLOCK_BUDGET = 12
private const val THINKING_MONO_LIMIT = 6_000
private const val THINKING_TOP_FADE_DP = 24

private data class ThinkingTail(
    /** Absolute block indices to render, oldest first. Empty for the mono tail. */
    val blockIndices: List<Int>,
    /** Non-null when the open block alone is too large for markdown. */
    val monoTail: String?,
)

/**
 * The reasoning body. While streaming it is a non-scrolling tail view: the
 * content is measured and pinned to the bottom edge, so the chat list stays the
 * only scrollable surface. When finished it becomes a normal LazyColumn whose
 * initial position is chosen once at creation and never changed afterwards.
 */
@Composable
private fun ThinkingBody(
    streaming: Boolean,
    blocks: List<String>,
    startAtEnd: Boolean,
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val style = reasoningMarkdownStyle()
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.4f)
        .coerceIn(160.dp, 300.dp)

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
            Crossfade(
                targetState = streaming,
                animationSpec = tween(150),
                label = "thinkingMode",
            ) { isStreaming ->
                if (isStreaming) {
                    ThinkingTailView(
                        blocks = blocks,
                        style = style,
                        maxHeight = maxHeight,
                        onCopyCode = onCopyCode,
                    )
                } else {
                    ThinkingHistory(
                        blocks = blocks,
                        style = style,
                        maxHeight = maxHeight,
                        startAtEnd = startAtEnd,
                        onCopyCode = onCopyCode,
                    )
                }
            }
        }
    }
}

/**
 * Bottom-aligned tail view for a live stream. It has no scroll state and no
 * gestures: the newest text is always at the bottom edge and the content slides
 * up as it grows. Only the last ~4,000 characters / 12 blocks are composed.
 */
@Composable
private fun ThinkingTailView(
    blocks: List<String>,
    style: MarkdownStyle,
    maxHeight: Dp,
    onCopyCode: (String) -> Unit,
) {
    val tail = remember(blocks) { buildThinkingTail(blocks) }
    val density = LocalDensity.current
    val maxHeightPx = with(density) { maxHeight.roundToPx() }
    val fadePx = with(density) { THINKING_TOP_FADE_DP.dp.toPx() }
    var contentHeight by remember { mutableStateOf(0) }
    var containerHeight by remember { mutableStateOf(0) }

    Layout(
        content = {
            val measured = Modifier.onSizeChanged { contentHeight = it.height }
            val monoTail = tail.monoTail
            if (monoTail != null) {
                KText(
                    monoTail,
                    modifier = measured,
                    color = style.textColor,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(style.codeSizeSp),
                    ),
                )
            } else {
                Column(
                    measured,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    tail.blockIndices.forEach { index ->
                        key(index) {
                            MarkdownBlockView(blocks[index], style, onCopyCode)
                        }
                    }
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { containerHeight = it.height }
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (contentHeight > containerHeight && containerHeight > 0) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            (fadePx / size.height).coerceIn(0f, 1f) to Color.Black,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) { measurables, constraints ->
        val content = measurables.first().measure(constraints.copy(maxHeight = Constraints.Infinity))
        val height = minOf(content.height, maxHeightPx)
        layout(constraints.maxWidth, height) {
            content.placeRelative(0, height - content.height)
        }
    }
}

private fun buildThinkingTail(blocks: List<String>): ThinkingTail {
    if (blocks.isEmpty()) return ThinkingTail(emptyList(), null)
    val open = blocks.last()
    if (open.length > THINKING_MONO_LIMIT) {
        val tail = open.takeLast(THINKING_MONO_LIMIT)
        val lineStart = tail.indexOf('\n')
        val text = if (lineStart >= 0) tail.substring(lineStart + 1) else tail
        return ThinkingTail(emptyList(), text)
    }
    var chars = 0
    val indices = ArrayList<Int>(THINKING_BLOCK_BUDGET)
    var index = blocks.lastIndex
    while (index >= 0) {
        indices.add(index)
        chars += blocks[index].length
        if (indices.size >= THINKING_BLOCK_BUDGET || chars >= THINKING_CHAR_BUDGET) break
        index--
    }
    indices.reverse()
    return ThinkingTail(indices, null)
}

/**
 * Finished reasoning: a normal scrollable list with default nested scroll. The
 * start position is chosen once when the state is created and never changed by
 * any effect.
 */
@Composable
private fun ThinkingHistory(
    blocks: List<String>,
    style: MarkdownStyle,
    maxHeight: Dp,
    startAtEnd: Boolean,
    onCopyCode: (String) -> Unit,
) {
    val initialIndex = if (startAtEnd) blocks.lastIndex.coerceAtLeast(0) else 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(
            items = blocks,
            key = { index, _ -> index },
            contentType = { _, _ -> 0 },
        ) { index, source ->
            MarkdownBlockView(source, style, onCopyCode)
        }
    }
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
