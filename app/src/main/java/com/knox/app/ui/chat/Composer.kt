package com.knox.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ide.FileIcon
import com.knox.app.util.PendingAttachment
import com.knox.app.util.humanFileSize

@Composable
fun Composer(
    input: String,
    onInputChange: (String) -> Unit,
    attachments: List<PendingAttachment>,
    /** A limit error, shown above the chips. */
    attachmentError: String? = null,
    onRemoveAttachment: (Long) -> Unit,
    onPickFiles: () -> Unit,
    onOpenModelSettings: () -> Unit,
    streaming: Boolean,
    sendEnabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(KnoxTheme.shapes.composer)
            .background(colors.surface)
            .border(1.dp, colors.border, KnoxTheme.shapes.composer)
            .padding(12.dp),
    ) {
        if (attachmentError != null) {
            KText(
                attachmentError,
                color = colors.danger,
                style = KnoxTheme.typography.small,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        if (attachments.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                attachments.forEach { attachment ->
                    AttachmentChip(attachment, onRemove = { onRemoveAttachment(attachment.id) })
                    Spacer(Modifier.width(8.dp))
                }
            }
        }

        BasicTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent),
            maxLines = 6,
            decorationBox = { innerTextField ->
                Box {
                    if (input.isEmpty()) {
                        KText(
                            "Message Knox",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.body,
                        )
                    }
                    innerTextField()
                }
            },
        )

        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIconButton(
                imageVector = Icons.Outlined.Settings,
                contentDescription = "Model settings",
                onClick = onOpenModelSettings,
                tint = colors.textPrimary,
                borderColor = colors.border,
                size = 44.dp,
                iconSize = 22.dp,
            )
            Spacer(Modifier.weight(1f))
            KnoxIconButton(
                imageVector = Icons.Outlined.Add,
                contentDescription = "Attach file",
                onClick = onPickFiles,
                tint = colors.textPrimary,
                borderColor = colors.border,
                size = 44.dp,
                iconSize = 22.dp,
            )
            Spacer(Modifier.width(8.dp))
            SendStopButton(
                streaming = streaming,
                enabled = sendEnabled,
                onSend = onSend,
                onStop = onStop,
            )
        }
    }
}

@Composable
private fun AttachmentChip(attachment: PendingAttachment, onRemove: () -> Unit) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(colors.accentChipBg)
            .border(1.dp, colors.accent, RoundedCornerShape(50))
            .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileIcon(
            name = attachment.name,
            isDirectory = false,
            expanded = false,
            size = 14.dp,
        )
        Spacer(Modifier.width(6.dp))
        KText(
            attachment.name,
            color = colors.accent,
            style = KnoxTheme.typography.small,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
        if (attachment.size > 0L) {
            Spacer(Modifier.width(6.dp))
            KText(
                humanFileSize(attachment.size),
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(50))
                .clickable { onRemove() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.Close, "Remove attachment", Modifier.size(14.dp), colors.accent)
        }
    }
}

@Composable
private fun SendStopButton(
    streaming: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(50)
    val active = streaming || enabled
    Box(
        Modifier
            .size(44.dp)
            .clip(shape)
            .background(if (active) colors.accent else colors.surface)
            .border(1.dp, if (active) colors.accent else colors.border, shape)
            .clickable(enabled = active) { if (streaming) onStop() else onSend() },
        contentAlignment = Alignment.Center,
    ) {
        if (streaming) {
            Box(Modifier.size(14.dp).background(Color.White))
        } else {
            KnoxIcon(
                Icons.Outlined.ArrowUpward,
                "Send",
                Modifier.size(22.dp),
                if (enabled) colors.onAccent else colors.textSecondary,
            )
        }
    }
}