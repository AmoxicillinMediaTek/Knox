package com.knox.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Psychology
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.MessageEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.markdown.reasoningMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.ThinkingParser
import com.knox.app.util.formatSeconds
import com.knox.app.vm.StreamingState

@Composable
fun UserMessageRow(
    message: MessageEntity,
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
    // <think> block are shown correctly without a database migration.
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
    onCopyCode: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(Modifier.fillMaxWidth()) {
        if (state.reasoning.isNotBlank()) {
            ThinkingAccordion(
                reasoning = state.reasoning,
                thinkingMs = state.thinkingMs,
                thinking = !state.answerStarted,
                streaming = true,
                onCopyCode = onCopyCode,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (state.content.isNotBlank()) {
            MarkdownText(
                state.content,
                style = answerMarkdownStyle(),
                streaming = true,
                onCopyCode = onCopyCode,
            )
        } else if (state.reasoning.isBlank()) {
            KText("...", color = colors.textSecondary, style = KnoxTheme.typography.body)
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

    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "accordionChevron")

    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    userToggled = true
                    expanded = !expanded
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            Spacer(Modifier.width(6.dp))
            KnoxIcon(
                Icons.Outlined.KeyboardArrowDown,
                null,
                Modifier.size(18.dp).rotate(rotation),
                colors.textSecondary,
            )
        }
        if (expanded) {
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
                MarkdownText(
                    markdown = reasoning,
                    modifier = Modifier.padding(start = 14.dp),
                    style = reasoningMarkdownStyle(),
                    streaming = streaming,
                    onCopyCode = onCopyCode,
                )
            }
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
) {
    Row(
        Modifier.padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.Outlined.ContentCopy, "Copy", onCopy)
        Spacer(Modifier.width(16.dp))
        ActionIcon(Icons.Outlined.SelectAll, "Select", onSelect)
        if (onEdit != null) {
            Spacer(Modifier.width(16.dp))
            ActionIcon(Icons.Outlined.Edit, "Edit", onEdit)
        }
        Spacer(Modifier.width(16.dp))
        ActionIcon(Icons.Outlined.Share, "Share", onShare)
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