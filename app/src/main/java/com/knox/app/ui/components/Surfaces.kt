package com.knox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.knox.app.ui.theme.KnoxTheme

@Composable
fun KnoxDivider(modifier: Modifier = Modifier, color: Color = KnoxTheme.colors.border) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

@Composable
fun CardContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KnoxTheme.shapes.card)
            .background(KnoxTheme.colors.settingsCard),
        content = content,
    )
}

@Composable
fun SettingRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    showChevron: Boolean = true,
    labelColor: Color? = null,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .heightIn(min = 68.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, null, Modifier.size(22.dp), colors.textSecondary)
        Spacer(Modifier.width(16.dp))
        KText(
            label,
            color = labelColor ?: colors.textPrimary,
            style = KnoxTheme.typography.row,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (value != null) {
            KText(value, color = colors.textSecondary, style = KnoxTheme.typography.secondary, maxLines = 1)
        }
        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            KnoxIcon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), colors.textSecondary)
        }
    }
}

@Composable
fun KnoxDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(KnoxTheme.shapes.card)
                .background(KnoxTheme.colors.settingsCard)
                .padding(20.dp),
            content = content,
        )
    }
}

@Composable
fun KnoxConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
) {
    KnoxDialog(onDismiss) {
        KText(title, style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KText(message, color = KnoxTheme.colors.textSecondary, style = KnoxTheme.typography.secondary)
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onDismiss, filled = false)
            Spacer(Modifier.width(10.dp))
            KnoxButton(
                confirmText,
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                danger = danger,
            )
        }
    }
}

/** In-layout modal sheet: a dimming backdrop plus a bottom-anchored panel. */
@Composable
fun KnoxBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(KnoxTheme.colors.scrim)
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(KnoxTheme.shapes.sheet)
                .background(KnoxTheme.colors.surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(vertical = 14.dp),
            content = content,
        )
    }
}
