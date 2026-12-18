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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.knox.app.data.db.MessageEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxAccordion
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.markdown.IncrementalMarkdownSplitter
import com.knox.app.ui.markdown.MarkdownBlock
import com.knox.app.ui.markdown.MarkdownBlockView
import com.knox.app.ui.markdown.MarkdownStyle
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.markdown.reasoningMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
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
    // The streaming snapshot is the authoritative overlay over the stored
    // partial row: ignore lower versions and never shrink the text.
    val overlayGuard = remember(state.messageId) { StreamingOverlayGuard() }
    val active = overlayGuard.accept(snapshot, state.messageId)
    val reasoning = active?.reasoning.orEmpty()
    val answer = active?.answer.orEmpty()
    val fallbackThinkingState = remember { ThinkingAccordionState(initialExpanded = !state.answerStarted) }
    val thinkingState = state.messageId
        ?.let { id -> thinkingStateFor(id, !state.answerStarted) }
        ?: fallbackThinkingState
    val tailKey = (state.messageId ?: 0L) to state.startedAt
    Column(Modifier.fillMaxWidth()) {
        if (reasoning.isNotBlank()) {
            ThinkingAccordion(
                state = thinkingState,
                reasoning = reasoning,
                thinkingMs = state.thinkingMs,
                thinking = !state.answerStarted,
                streaming = state.active,
                tailKey = tailKey,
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
}

/**
 * Version + length guard for the streaming overlay. A stored Room copy can
 * arrive later with older text; the live snapshot always wins while streaming.
 */
private class StreamingOverlayGuard {
    private var messageId: Long? = null
    private var version = -1L
    private var reasoning = ""
    private var answer = ""
    private var lastAccepted: StreamingSnapshot? = null

    fun accept(incoming: StreamingSnapshot, expectedId: Long?): StreamingSnapshot? {
        if (incoming.messageId == null) {
            if (expectedId == null) {
                messageId = null
                version = -1L
                reasoning = ""
                answer = ""
                lastAccepted = null
                return null
            }
            return lastAccepted
        }
        if (expectedId == null || incoming.messageId != expectedId) return lastAccepted
        if (messageId == expectedId) {
            if (incoming.version < version) return lastAccepted
            if (incoming.reasoning.length < reasoning.length ||
                incoming.answer.length < answer.length
            ) {
                return lastAccepted
            }
        }
        messageId = incoming.messageId
        version = incoming.version
        reasoning = incoming.reasoning
        answer = incoming.answer
        lastAccepted = incoming
        return incoming
    }
}

@Composable
fun ThinkingAccordion(
    state: ThinkingAccordionState,
    reasoning: String,
    thinkingMs: Long?,
    thinking: Boolean,
    streaming: Boolean,
    onCopyCode: (String) -> Unit,
    tailKey: Any = 0L,
) {
    val colors = KnoxTheme.colors

    LaunchedEffect(thinking) {
        if (!state.userToggled) state.expanded = thinking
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
        // Mode A (streaming tail) is only the automatic streaming view. Once
        // the stream ends, or the user expands the accordion manually, mode B
        // renders the full block markdown with the shared renderer.
        val fullMode = !streaming || state.userToggled
        ThinkingBody(
            streaming = streaming,
            fullMode = fullMode,
            reasoning = reasoning,
            tailKey = tailKey,
            onCopyCode = onCopyCode,
        )
    }
}

private const val THINKING_TOP_FADE_DP = 24

/**
 * The thinking body has two modes:
 * - Mode A: one bottom-aligned Text of a pure styled AnnotatedString tail,
 *   measured once per flush with a monotonic locked height.
 * - Mode B: full block markdown via the shared incremental renderer, starting
 *   at the top with stable block ids and no empty initial frames.
 */
@Composable
private fun ThinkingBody(
    streaming: Boolean,
    fullMode: Boolean,
    reasoning: String,
    tailKey: Any,
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val style = reasoningMarkdownStyle()
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxHeight = remember(screenHeightDp) {
        (screenHeightDp.dp * 0.4f).coerceIn(160.dp, 300.dp)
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
            Crossfade(
                targetState = fullMode,
                animationSpec = tween(150),
                label = "thinkingMode",
            ) { full ->
                if (full) {
                    val splitter = remember { IncrementalMarkdownSplitter() }
                    val blocks = remember(reasoning, streaming) {
                        if (reasoning.isEmpty()) {
                            emptyList()
                        } else {
                            splitter.update(reasoning, streaming = streaming)
                        }
                    }
                    ThinkingHistory(
                        blocks = blocks,
                        style = style,
                        maxHeight = maxHeight,
                        onCopyCode = onCopyCode,
                    )
                } else {
                    ThinkingTailView(
                        reasoning = reasoning,
                        streaming = streaming,
                        style = style,
                        maxHeight = maxHeight,
                        tailKey = tailKey,
                    )
                }
            }
        }
    }
}

private class ThinkingTailHeightLock {
    var lockedHeight: Int = 0
    var overflowing: Boolean = false
}

/**
 * Bottom-aligned streaming tail. The whole tail is one BasicText with a
 * pre-styled AnnotatedString; the custom Layout measures it once per flush
 * with maxHeight = Infinity and never shrinks its height while streaming.
 */
@Composable
private fun ThinkingTailView(
    reasoning: String,
    streaming: Boolean,
    style: MarkdownStyle,
    maxHeight: Dp,
    tailKey: Any,
) {
    val colors = KnoxTheme.colors
    val fontScale = KnoxTheme.fontScale
    val baseTextStyle = remember(fontScale, style) {
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (style.baseSizeSp * fontScale).sp,
            color = style.textColor,
            lineHeight = (22f * fontScale).sp,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }
    val spec = remember(baseTextStyle, style.textColor, style.mutedColor, style.linkColor) {
        StreamingThinkingStyler.defaultSpec(
            baseStyle = baseTextStyle,
            textColor = style.textColor,
            codeColor = style.mutedColor,
            linkColor = style.linkColor,
        )
    }
    val styler = remember(tailKey, spec) { StreamingThinkingStyler(spec) }
    val annotated = remember(reasoning, styler) { styler.styled(reasoning) }
    val lock = remember(tailKey, streaming) { ThinkingTailHeightLock() }
    val density = LocalDensity.current
    val maxHeightPx = with(density) { maxHeight.roundToPx() }
    val fadePx = with(density) { THINKING_TOP_FADE_DP.dp.toPx() }
    val fadeColor = colors.background

    Layout(
        content = {
            BasicText(
                text = annotated,
                style = baseTextStyle,
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .clipToBounds()
            .drawWithContent {
                drawContent()
                if (lock.overflowing && fadePx > 0f) {
                    val fadeHeight = minOf(fadePx, size.height)
                    if (fadeHeight > 0f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(fadeColor, Color.Transparent),
                                startY = 0f,
                                endY = fadeHeight,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(size.width, fadeHeight),
                        )
                    }
                }
            },
    ) { measurables, constraints ->
        val content = measurables.first().measure(
            constraints.copy(maxHeight = Constraints.Infinity),
        )
        val height = maxOf(lock.lockedHeight, minOf(content.height, maxHeightPx))
        lock.lockedHeight = height
        lock.overflowing = content.height > height
        layout(constraints.maxWidth, height) {
            content.placeRelative(0, height - content.height)
        }
    }
}

/**
 * Finished reasoning: full block markdown in one scrollable column, always
 * starting at the top. Block ids come from the shared splitter and every block
 * renders immediately from the stale-while-revalidate parser.
 */
@Composable
private fun ThinkingHistory(
    blocks: List<MarkdownBlock>,
    style: MarkdownStyle,
    maxHeight: Dp,
    onCopyCode: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        blocks.forEach { block ->
            MarkdownBlockView(block, style, onCopyCode)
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
