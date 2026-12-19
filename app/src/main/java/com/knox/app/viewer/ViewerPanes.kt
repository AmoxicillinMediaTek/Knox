package com.knox.app.viewer

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.knox.app.ide.FileIcon
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
internal fun SegmentChip(
    text: String,
    selected: Boolean,
    light: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) colors.accent else if (light) Color(0xFFE5E7EB) else Color(0xFF262626),
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        KText(
            text,
            color = if (selected) colors.onAccent else colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f), fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
internal fun ViewerSmallButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(18.dp), tint)
    }
}

/**
 * Shared find bar. The file viewer uses the first row; the IDE enables the
 * collapsible Replace row with [onToggleReplace] and the replace callbacks.
 */
@Composable
internal fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    index: Int,
    count: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    replaceOpen: Boolean = false,
    onToggleReplace: (() -> Unit)? = null,
    replaceQuery: String = "",
    onReplaceQueryChange: ((String) -> Unit)? = null,
    onReplace: (() -> Unit)? = null,
    onReplaceAll: (() -> Unit)? = null,
) {
    val colors = KnoxTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.settingsCard)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (query.isEmpty()) {
                    KText("Search", color = colors.textSecondary, style = KnoxTheme.typography.small)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onToggleMatchCase() }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            ) {
                KText(
                    "Aa",
                    color = if (matchCase) colors.accent else colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(13f),
                        fontWeight = if (matchCase) FontWeight.Bold else FontWeight.Normal,
                    ),
                )
            }
            KText(
                if (count > 0) "$index of $count" else "0 of 0",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            ViewerSmallButton(Icons.Outlined.KeyboardArrowUp, "Previous match", colors.textPrimary, onPrevious)
            ViewerSmallButton(Icons.Outlined.KeyboardArrowDown, "Next match", colors.textPrimary, onNext)
            if (onToggleReplace != null) {
                ViewerSmallButton(
                    Icons.Outlined.Edit,
                    if (replaceOpen) "Hide replace" else "Show replace",
                    if (replaceOpen) colors.accent else colors.textPrimary,
                    onToggleReplace,
                )
            }
            ViewerSmallButton(Icons.Outlined.Close, "Close search", colors.textPrimary, onClose)
        }
        if (replaceOpen && onReplaceQueryChange != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.settingsCard)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (replaceQuery.isEmpty()) {
                        KText("Replace", color = colors.textSecondary, style = KnoxTheme.typography.small)
                    }
                    BasicTextField(
                        value = replaceQuery,
                        onValueChange = onReplaceQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onReplace?.invoke() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    KText("Replace", color = colors.accent, style = KnoxTheme.typography.small)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onReplaceAll?.invoke() }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    KText("Replace all", color = colors.accent, style = KnoxTheme.typography.small)
                }
            }
        }
    }
}

@Composable
internal fun SymbolBar(onSymbol: (String) -> Unit) {
    val symbols = listOf(
        "Tab", "(", ")", "{", "}", "[", "]", "<", ">", "\"", "'", ";", ":",
        "/", "\\", "=", "+", "-", "*", "&", "|", "#", "$", "_",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF262626))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        symbols.forEach { symbol ->
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF333333))
                    .clickable { onSymbol(symbol) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                KText(symbol, color = Color.White, style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)))
            }
        }
    }
}

internal data class ImageLoad(val bitmap: ImageBitmap?, val attempted: Boolean)

@Composable
internal fun ImagePane(
    file: File,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val load by produceState(ImageLoad(null, false), file) {
        value = withContext(Dispatchers.IO) {
            ImageLoad(decodeSampled(file), true)
        }
    }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    val colors = KnoxTheme.colors

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            !load.attempted -> KnoxSpinner(size = 24.dp, color = colors.textSecondary)
            load.bitmap != null -> Image(
                bitmap = load.bitmap!!,
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .pointerInput(file) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(file) {
                        detectTapGestures(
                            onDoubleTap = {
                                scale = if (scale > 1f) 1f else 2f
                                offset = Offset.Zero
                            },
                        )
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                KText("Can't open this image", color = colors.textSecondary, style = KnoxTheme.typography.body)
                Spacer(Modifier.height(10.dp))
                Row {
                    KnoxButton("Share", onClick = onShare, filled = false)
                    Spacer(Modifier.width(8.dp))
                    KnoxButton("Save", onClick = onSave, filled = false)
                }
            }
        }
    }
}

@Composable
internal fun InfoPane(
    name: String,
    info: ViewerContent.Info,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(colors.settingsCard),
            contentAlignment = Alignment.Center,
        ) {
            FileIcon(name = name, isDirectory = false, expanded = false, size = 30.dp)
        }
        Spacer(Modifier.height(14.dp))
        KText(
            name,
            color = colors.textPrimary,
            style = KnoxTheme.typography.title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        val extension = info.extension.ifBlank { "FILE" }
        KText(
            "$extension · ${humanSize(info.size)} · ${info.mime}",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
        )
        if (info.binary) {
            Spacer(Modifier.height(4.dp))
            KText(
                "This file can't be shown as text.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
            )
        }
        Spacer(Modifier.height(18.dp))
        Row {
            KnoxButton("Share", onClick = onShare, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton("Save", onClick = onSave, filled = false)
        }
    }
}

internal fun decodeSampled(file: File): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
} catch (_: Throwable) {
    null
}

internal fun shareViewerFile(context: Context, file: File, mime: String) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime.ifBlank { "application/octet-stream" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "Share file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Throwable) {
        context.toast("Could not share file")
    }
}

internal fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
