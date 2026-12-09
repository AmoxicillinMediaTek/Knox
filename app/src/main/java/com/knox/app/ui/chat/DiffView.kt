package com.knox.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.knox.app.tools.DiffKind
import com.knox.app.tools.DiffLine
import com.knox.app.tools.DiffType
import com.knox.app.tools.FileDiff
import com.knox.app.ui.components.KText
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp

/**
 * Renders write/edit hunks in a dark (or light) monospace block. The block
 * scrolls in both directions, and each tinted row is as wide as the scrolled
 * content so the background covers the whole line.
 */
@Composable
fun DiffView(diff: FileDiff, modifier: Modifier = Modifier) {
    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    val blockBg = if (light) Color(0xFFF5F5F5) else Color(0xFF1C1C1C)
    val addBg = if (light) Color(0xFFE6F6EC) else Color(0xFF12261A)
    val addText = if (light) Color(0xFF166534) else Color(0xFF86EFAC)
    val delBg = if (light) Color(0xFFFDECEC) else Color(0xFF2A1717)
    val delText = if (light) Color(0xFFB42318) else Color(0xFFFCA5A5)
    val ctxText = if (light) Color(0xFF6B7280) else Color(0xFF8E8E93)
    val emphasisAdd = if (light) Color(0xFFB7E4C7) else Color(0xFF1F5F36)
    val emphasisDel = if (light) Color(0xFFF7C7C7) else Color(0xFF6B2222)
    val numberColor = Color(0xFF6B7280)

    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val scaledStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(12f))
    val numberStyle = scaledStyle.copy(fontSize = scaledSp(11f))

    val lines = remember(diff) {
        diff.hunks.flatMap { it.lines }.map { it.copy(text = it.text.replace("\t", "    ")) }
    }
    val numbers = remember(lines) { lines.mapNotNull { it.oldNo ?: it.newNo }.maxOrNull() ?: 0 }
    val hasNumbers = numbers > 0
    val maxDigits = numbers.toString().length

    val emphasis = remember(lines, hasNumbers) {
        if (hasNumbers) emphasisRanges(lines) else emptyMap()
    }

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val charWidthPx = remember(scaledStyle) {
        measurer.measure("0", scaledStyle, softWrap = false).size.width.toFloat()
    }
    val longest = remember(lines) { lines.maxOfOrNull { it.text.length } ?: 0 }
    val numberWidth = with(density) { (maxDigits * charWidthPx + 6.dp.toPx()).toDp() }
    val gutterPx = if (hasNumbers) with(density) { (numberWidth * 2).toPx() } else 0f
    val signPx = with(density) { 12.dp.toPx() }
    val textPx = longest * charWidthPx
    val contentDp = with(density) { (gutterPx + signPx + textPx + 24.dp.toPx()).toDp() }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(blockBg),
    ) {
        val width = maxOf(maxWidth, contentDp)
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(horizontal)
                .verticalScroll(vertical),
        ) {
            Column(Modifier.width(width)) {
                var lineIndex = 0
                diff.hunks.forEach { hunk ->
                    if (hasNumbers && (hunk.oldStart > 0 || hunk.newStart > 0)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(if (light) Color(0xFFDBEAFE) else Color(0xFF1A2547))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            BasicText(
                                text = "@@ -${hunk.oldStart},${hunk.oldLines} " +
                                    "+${hunk.newStart},${hunk.newLines} @@",
                                style = scaledStyle.copy(
                                    color = if (light) Color(0xFF1E40AF) else Color(0xFF7DD3FC),
                                ),
                                softWrap = false,
                                maxLines = 1,
                            )
                        }
                    }
                    hunk.lines.forEach { _ ->
                        val index = lineIndex
                        val line = lines[index]
                        lineIndex++
                        val background = when (line.type) {
                            DiffType.ADD -> addBg
                            DiffType.DEL -> delBg
                            DiffType.CTX -> Color.Transparent
                        }
                        val color = when (line.type) {
                            DiffType.ADD -> addText
                            DiffType.DEL -> delText
                            DiffType.CTX -> ctxText
                        }
                        val span = emphasis[index]
                        val text = if (span != null) {
                            buildAnnotatedString {
                                append(line.text)
                                addStyle(
                                    SpanStyle(
                                        background = if (line.type == DiffType.ADD) emphasisAdd else emphasisDel,
                                    ),
                                    span.first,
                                    span.last + 1,
                                )
                            }
                        } else {
                            AnnotatedString(line.text)
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(background),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasNumbers) {
                                NumberCell(line.oldNo, numberWidth, numberColor, numberStyle)
                                NumberCell(line.newNo, numberWidth, numberColor, numberStyle)
                            }
                            BasicText(
                                text = when (line.type) {
                                    DiffType.ADD -> "+"
                                    DiffType.DEL -> "-"
                                    DiffType.CTX -> " "
                                },
                                style = scaledStyle.copy(color = color),
                                modifier = Modifier.width(12.dp),
                                softWrap = false,
                                maxLines = 1,
                            )
                            BasicText(
                                text = text,
                                style = scaledStyle.copy(color = color),
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                }
                if (diff.truncated > 0) {
                    KText(
                        "${diff.truncated} more lines not shown",
                        color = ctxText,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NumberCell(
    value: Int?,
    width: androidx.compose.ui.unit.Dp,
    color: Color,
    style: TextStyle,
) {
    BasicText(
        text = value?.toString().orEmpty(),
        style = style.copy(color = color, textAlign = TextAlign.End),
        modifier = Modifier.width(width).padding(end = 4.dp),
        softWrap = false,
        maxLines = 1,
    )
}

/**
 * For a removed line immediately followed by an added line, mark the middle
 * that actually changed (common prefix and suffix removed).
 */
private fun emphasisRanges(lines: List<DiffLine>): Map<Int, IntRange> {
    if (lines.size < 2) return emptyMap()
    val result = HashMap<Int, IntRange>()
    for (i in 1 until lines.size) {
        val previous = lines[i - 1]
        val current = lines[i]
        if (previous.type != DiffType.DEL || current.type != DiffType.ADD) continue
        val oldText = previous.text
        val newText = current.text
        var prefix = 0
        while (prefix < oldText.length && prefix < newText.length &&
            oldText[prefix] == newText[prefix]
        ) {
            prefix++
        }
        var suffix = 0
        while (suffix < oldText.length - prefix && suffix < newText.length - prefix &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) {
            suffix++
        }
        val oldRange = prefix until (oldText.length - suffix)
        val newRange = prefix until (newText.length - suffix)
        if (!oldRange.isEmpty()) result[i - 1] = oldRange
        if (!newRange.isEmpty()) result[i] = newRange
    }
    return result
}

/** Header stats: +added, −removed, "New" chip or "No changes". */
@Composable
fun DiffStats(diff: FileDiff) {
    val colors = KnoxTheme.colors
    when (diff.kind) {
        DiffKind.NEW -> DiffChip("New", colors.accent, colors.accentChipBg)
        DiffKind.UNCHANGED -> KText(
            "No changes",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
        )

        DiffKind.MODIFIED -> {
            if (diff.added > 0) {
                KText(
                    "+${diff.added}",
                    color = Color(0xFF34D399),
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(12f),
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    ),
                )
            }
            if (diff.added > 0 && diff.removed > 0) {
                androidx.compose.foundation.layout.Spacer(Modifier.width(5.dp))
            }
            if (diff.removed > 0) {
                KText(
                    "−${diff.removed}",
                    color = Color(0xFFFF5C5C),
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(12f),
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    ),
                )
            }
        }

        DiffKind.SKIPPED -> Unit
    }
}

@Composable
private fun DiffChip(text: String, color: Color, background: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        KText(
            text,
            color = color,
            style = KnoxTheme.typography.small.copy(
                fontSize = scaledSp(12f),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            ),
        )
    }
}