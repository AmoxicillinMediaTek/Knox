package com.knox.app.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.knox.app.tools.DiffKind
import com.knox.app.tools.DiffLine
import com.knox.app.tools.DiffSummary
import com.knox.app.tools.DiffType
import com.knox.app.tools.FileDiff
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * A fully pre-built, immutable row. One [AnnotatedString] already contains the
 * gutter, sign and text (plus optional intra-line highlight), so rendering a
 * row is a single text draw with no per-frame measurement or string building.
 */
@Immutable
private data class DiffRenderRow(
    val key: String,
    val contentType: Int,
    val text: AnnotatedString,
    val textColor: Color,
    val background: Color,
)

@Immutable
private data class DiffRenderModel(
    val rows: List<DiffRenderRow>,
    val maxChars: Int,
)

/** Small LRU keyed by stored message id and resolved light/dark theme. */
private object DiffModelCache {
    private const val MAX = 20
    private val cache = object : LinkedHashMap<Long, DiffRenderModel>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, DiffRenderModel>?): Boolean =
            size > MAX
    }

    @Synchronized
    fun get(key: Long): DiffRenderModel? = cache[key]

    @Synchronized
    fun put(key: Long, model: DiffRenderModel) {
        cache[key] = model
    }
}

/**
 * Virtualized write/edit diff. The model is built off the main thread (and
 * cached), rows are fixed-height, and only visible rows are composed. The outer
 * box scrolls horizontally by an explicit width derived from the longest row;
 * no scroll state is read during composition.
 */
@Composable
fun DiffView(diff: FileDiff, cacheKey: Long, modifier: Modifier = Modifier) {
    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    val modelKey = cacheKey * 2L + if (light) 1L else 0L
    var model by remember(modelKey) { mutableStateOf(DiffModelCache.get(modelKey)) }
    LaunchedEffect(modelKey) {
        if (model == null) {
            model = withContext(Dispatchers.Default) {
                DiffModelCache.get(modelKey) ?: buildRenderModel(diff, light).also {
                    DiffModelCache.put(modelKey, it)
                }
            }
        }
    }

    val blockBg = if (light) Color(0xFFF5F5F5) else Color(0xFF1C1C1C)
    val density = LocalDensity.current
    val lineHeight = scaledSp(16f)
    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = scaledSp(12f),
        lineHeight = lineHeight,
    )
    // Measured exactly once, never per row or per scroll frame.
    val measurer = rememberTextMeasurer()
    val charWidthPx = remember(measurer, textStyle) {
        measurer.measure("0", textStyle, softWrap = false).size.width.toFloat()
    }
    val rowHeight = with(density) { lineHeight.toDp() }
    val horizontal = rememberScrollState()

    Box(
        modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(12.dp))
            .drawBehind { drawRect(blockBg) },
    ) {
        val current = model
        if (current == null) {
            Box(
                Modifier.fillMaxWidth().height(80.dp),
                contentAlignment = Alignment.Center,
            ) {
                KnoxSpinner(size = 18.dp, color = colors.textSecondary)
            }
            return@Box
        }
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            val contentWidth = maxOf(
                maxWidth,
                with(density) {
                    (current.maxChars * charWidthPx + 16.dp.toPx()).toDp()
                },
            )
            Box(Modifier.horizontalScroll(horizontal)) {
                LazyColumn(
                    modifier = Modifier
                        .width(contentWidth)
                        .heightIn(max = 320.dp),
                ) {
                    itemsIndexed(
                        items = current.rows,
                        key = { _, row -> row.key },
                        contentType = { _, row -> row.contentType },
                    ) { _, row ->
                        BasicText(
                            text = row.text,
                            style = textStyle.copy(color = row.textColor),
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(rowHeight)
                                .drawBehind { drawRect(row.background) }
                                .padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun buildRenderModel(diff: FileDiff, light: Boolean): DiffRenderModel {
    val addBg = if (light) Color(0xFFE6F6EC) else Color(0xFF12261A)
    val addText = if (light) Color(0xFF166534) else Color(0xFF86EFAC)
    val delBg = if (light) Color(0xFFFDECEC) else Color(0xFF2A1717)
    val delText = if (light) Color(0xFFB42318) else Color(0xFFFCA5A5)
    val ctxText = if (light) Color(0xFF6B7280) else Color(0xFF8E8E93)
    val emphasisAdd = if (light) Color(0xFFB7E4C7) else Color(0xFF1F5F36)
    val emphasisDel = if (light) Color(0xFFF7C7C7) else Color(0xFF6B2222)
    val numberColor = Color(0xFF6B7280)
    val hunkBg = if (light) Color(0xFFDBEAFE) else Color(0xFF1A2547)
    val hunkText = if (light) Color(0xFF1E40AF) else Color(0xFF7DD3FC)

    val hasNumbers = diff.hunks.any { hunk ->
        hunk.lines.any { it.oldNo != null || it.newNo != null }
    }
    val rows = ArrayList<DiffRenderRow>()
    var maxChars = 0
    diff.hunks.forEachIndexed { hunkIndex, hunk ->
        if (hasNumbers && (hunk.oldStart > 0 || hunk.newStart > 0)) {
            val header = "@@ -${hunk.oldStart},${hunk.oldLines} +${hunk.newStart},${hunk.newLines} @@"
            maxChars = maxOf(maxChars, header.length)
            rows.add(
                DiffRenderRow(
                    key = "h$hunkIndex",
                    contentType = 0,
                    text = AnnotatedString(header),
                    textColor = hunkText,
                    background = hunkBg,
                ),
            )
        }
        val emphasis = emphasisRanges(hunk.lines)
        hunk.lines.forEachIndexed { lineIndex, line ->
            val expanded = line.text.replace("\t", "    ")
            val sign = when (line.type) {
                DiffType.ADD -> "+"
                DiffType.DEL -> "-"
                DiffType.CTX -> " "
            }
            val textColor = when (line.type) {
                DiffType.ADD -> addText
                DiffType.DEL -> delText
                DiffType.CTX -> ctxText
            }
            val background = when (line.type) {
                DiffType.ADD -> addBg
                DiffType.DEL -> delBg
                DiffType.CTX -> Color.Transparent
            }
            val annotated = buildAnnotatedString {
                if (hasNumbers) {
                    val gutter = formatNumber(line.oldNo) + " " + formatNumber(line.newNo)
                    append(gutter)
                    addStyle(SpanStyle(color = numberColor), 0, gutter.length)
                    append(' ')
                }
                append(sign)
                append(' ')
                val textStart = length
                append(expanded)
                val span = emphasis[lineIndex]
                if (span != null && !span.isEmpty()) {
                    addStyle(
                        SpanStyle(
                            background = if (line.type == DiffType.ADD) emphasisAdd else emphasisDel,
                        ),
                        textStart + span.first,
                        textStart + span.last + 1,
                    )
                }
            }
            maxChars = maxOf(maxChars, annotated.length)
            rows.add(
                DiffRenderRow(
                    key = "l$hunkIndex:$lineIndex",
                    contentType = when (line.type) {
                        DiffType.ADD -> 1
                        DiffType.DEL -> 2
                        DiffType.CTX -> 3
                    },
                    text = annotated,
                    textColor = textColor,
                    background = background,
                ),
            )
        }
    }
    if (diff.truncated > 0) {
        val more = "${diff.truncated} more lines not shown"
        maxChars = maxOf(maxChars, more.length)
        rows.add(
            DiffRenderRow(
                key = "more",
                contentType = 4,
                text = AnnotatedString(more),
                textColor = ctxText,
                background = Color.Transparent,
            ),
        )
    }
    return DiffRenderModel(rows = rows, maxChars = maxChars)
}

private fun formatNumber(value: Int?): String =
    value?.let { String.format(Locale.US, "%4d", it) } ?: "    "

/**
 * For a removed line immediately followed by an added line, mark the middle
 * that actually changed. Long pairs are skipped entirely.
 */
private fun emphasisRanges(lines: List<DiffLine>): Map<Int, IntRange> {
    if (lines.size < 2) return emptyMap()
    val result = HashMap<Int, IntRange>()
    for (i in 1 until lines.size) {
        val previous = lines[i - 1]
        val current = lines[i]
        if (previous.type != DiffType.DEL || current.type != DiffType.ADD) continue
        val oldText = previous.text.replace("\t", "    ")
        val newText = current.text.replace("\t", "    ")
        if (oldText.length > 300 || newText.length > 300) continue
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
fun DiffStats(summary: DiffSummary) {
    val colors = KnoxTheme.colors
    when (summary.kind) {
        DiffKind.NEW -> DiffChip("New", colors.accent, colors.accentChipBg)
        DiffKind.UNCHANGED -> KText(
            "No changes",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
        )

        DiffKind.MODIFIED -> {
            if (summary.added > 0) {
                KText(
                    "+${summary.added}",
                    color = Color(0xFF34D399),
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(12f),
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
            if (summary.added > 0 && summary.removed > 0) {
                Spacer(Modifier.width(5.dp))
            }
            if (summary.removed > 0) {
                KText(
                    "−${summary.removed}",
                    color = Color(0xFFFF5C5C),
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(12f),
                        fontWeight = FontWeight.Bold,
                    ),
                )
            }
            summary.note?.takeIf { summary.added == 0 && summary.removed == 0 }?.let { note ->
                KText(
                    note,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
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
            .drawBehind { drawRect(background) }
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        KText(
            text,
            color = color,
            style = KnoxTheme.typography.small.copy(
                fontSize = scaledSp(12f),
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}
