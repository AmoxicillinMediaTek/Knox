package com.knox.app.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Visual parameters shared by every markdown use (answer and reasoning). */
@Immutable
data class MarkdownStyle(
    val textColor: Color,
    val mutedColor: Color,
    val baseSizeSp: Float,
    val headingSizesSp: List<Float>,
    val headingWeight: FontWeight,
    val codeTextColor: Color,
    val codeBackground: Color,
    val codeSizeSp: Float,
    val linkColor: Color,
)

@Composable
fun answerMarkdownStyle(): MarkdownStyle {
    val colors = KnoxTheme.colors
    return MarkdownStyle(
        textColor = colors.textPrimary,
        mutedColor = colors.textSecondary,
        baseSizeSp = 16f,
        headingSizesSp = listOf(22f, 20f, 18f, 16f),
        headingWeight = FontWeight.Bold,
        codeTextColor = colors.textPrimary,
        codeBackground = colors.codeBackground,
        codeSizeSp = 14f,
        linkColor = colors.accent,
    )
}

@Composable
fun reasoningMarkdownStyle(): MarkdownStyle {
    val colors = KnoxTheme.colors
    val reasoningColor = Color(0xFF8E8E93)
    return MarkdownStyle(
        textColor = reasoningColor,
        mutedColor = Color(0xFF7A7A80),
        baseSizeSp = 15f,
        // Thinking headings stay the same size while streaming and in history.
        headingSizesSp = listOf(15f, 15f, 15f, 15f),
        headingWeight = FontWeight.SemiBold,
        codeTextColor = reasoningColor,
        codeBackground = Color(0xFF1C1C1C),
        codeSizeSp = 14f,
        linkColor = colors.accent,
    )
}

/** Fixed line height shared by every block type so open blocks never reflow. */
private fun MarkdownStyle.fixedLineHeightSp(): Float =
    if (baseSizeSp >= 16f) 24f else 22f

@Composable
private fun markdownLineHeightStyle(): LineHeightStyle =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    )

@Composable
private fun baseTextStyle(style: MarkdownStyle): TextStyle =
    TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = scaledSp(style.baseSizeSp),
        color = style.textColor,
        lineHeight = scaledSp(style.fixedLineHeightSp()),
        lineHeightStyle = markdownLineHeightStyle(),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: MarkdownStyle? = null,
    streaming: Boolean = false,
    onCopyCode: (String) -> Unit = {},
) {
    val effective = style ?: answerMarkdownStyle()
    val splitter = remember { IncrementalMarkdownSplitter() }
    val blocks = remember(markdown, streaming) {
        if (markdown.isEmpty()) emptyList() else splitter.update(markdown, streaming = streaming)
    }
    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            key(block.id) {
                if (index > 0) Spacer(Modifier.height(10.dp))
                MarkdownBlockView(block, effective, onCopyCode)
            }
        }
    }
}

private const val SYNC_PARSE_LIMIT = 2_000

private class ParsedBlockHolder {
    var last: List<MdBlock>? = null
}

/**
 * Renders one stable top-level block. Parsing is stale-while-revalidate:
 * small blocks parse synchronously; large open blocks keep their last parsed
 * result (never null, empty or zero height) while a new parse runs off the
 * main thread. The previous result is replaced only when the newer parse for
 * the same source completes.
 */
@Composable
internal fun MarkdownBlockView(
    block: MarkdownBlock,
    style: MarkdownStyle,
    onCopyCode: (String) -> Unit,
) {
    val source = block.source
    val holder = remember(block.id) { ParsedBlockHolder() }
    val cached = MarkdownBlockCache.get(source)
    val syncParsed = if (cached == null &&
        (source.length <= SYNC_PARSE_LIMIT || holder.last == null)
    ) {
        MarkdownBlockCache.parseAndCache(source)
    } else {
        null
    }
    val immediate: List<MdBlock>? = cached ?: syncParsed ?: holder.last
    if (immediate != null) holder.last = immediate
    var asyncResult by remember(block.id) { mutableStateOf<Pair<String, List<MdBlock>>?>(null) }
    val fresh = asyncResult?.takeIf { it.first == source }?.second
    val parsedBlocks = fresh ?: immediate ?: MarkdownBlockCache.parseAndCache(source)
    val blocks = if (parsedBlocks.isEmpty() && source.isNotEmpty()) {
        // Never render a zero-height block while a source is non-empty.
        listOf(MdBlock.Paragraph(source))
    } else {
        parsedBlocks
    }
    if (cached == null && syncParsed == null) {
        LaunchedEffect(block.id, source) {
            val parsed = withContext(Dispatchers.Default) {
                MarkdownBlockCache.parseAndCache(source)
            }
            holder.last = parsed
            asyncResult = source to parsed
        }
    }
    RenderBlocks(blocks, style, onCopyCode, openBlock = block.open)
}

@Composable
private fun RenderBlocks(
    blocks: List<MdBlock>,
    style: MarkdownStyle,
    onCopyCode: (String) -> Unit,
    openBlock: Boolean,
) {
    blocks.forEachIndexed { index, block ->
        if (index > 0) Spacer(Modifier.height(10.dp))
        RenderMdBlock(block, style, onCopyCode, openBlock)
    }
}

@Composable
private fun RenderMdBlock(
    block: MdBlock,
    effective: MarkdownStyle,
    onCopyCode: (String) -> Unit,
    openBlock: Boolean,
) {
    when (block) {
        is MdBlock.Heading -> {
            val size = if (openBlock) {
                effective.baseSizeSp
            } else {
                effective.headingSizesSp.getOrElse(block.level - 1) { effective.baseSizeSp }
            }
            val weight = if (openBlock) FontWeight.SemiBold else effective.headingWeight
            RichInline(
                text = block.text,
                style = baseTextStyle(effective).copy(
                    fontSize = scaledSp(size),
                    fontWeight = weight,
                ),
                styleSpec = effective,
            )
        }

        is MdBlock.Paragraph -> RichInline(
            text = block.text,
            style = baseTextStyle(effective),
            styleSpec = effective,
        )

        is MdBlock.Bullet -> Column {
            block.items.forEach { item ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    KText("•", color = effective.mutedColor, style = baseTextStyle(effective))
                    Spacer(Modifier.width(10.dp))
                    RichInline(
                        text = item,
                        style = baseTextStyle(effective),
                        styleSpec = effective,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        is MdBlock.Ordered -> Column {
            block.items.forEach { (number, item) ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    KText("$number.", color = effective.mutedColor, style = baseTextStyle(effective))
                    Spacer(Modifier.width(10.dp))
                    RichInline(
                        text = item,
                        style = baseTextStyle(effective),
                        styleSpec = effective,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        is MdBlock.Code -> CodeBlock(
            language = block.language,
            code = block.code,
            style = effective,
            onCopyCode = onCopyCode,
            openBlock = openBlock,
        )

        is MdBlock.Quote -> Row(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(48.dp)
                    .background(effective.mutedColor),
            )
            Spacer(Modifier.width(12.dp))
            RichInline(
                text = block.text,
                style = baseTextStyle(effective),
                styleSpec = effective,
                color = effective.mutedColor,
                modifier = Modifier.weight(1f),
            )
        }

        is MdBlock.Table -> TableBlock(block.header, block.rows, effective)

        MdBlock.Rule -> Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(effective.mutedColor.copy(alpha = 0.4f)),
        )
    }
}

@Composable
private fun RichInline(
    text: String,
    style: TextStyle,
    styleSpec: MarkdownStyle,
    modifier: Modifier = Modifier,
    color: Color = styleSpec.textColor,
) {
    val annotated = remember(text, color, styleSpec) { inlineAnnotated(text, styleSpec) }
    BasicText(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
    )
}

@Composable
private fun CodeBlock(
    language: String,
    code: String,
    style: MarkdownStyle,
    onCopyCode: (String) -> Unit,
    openBlock: Boolean,
) {
    val codeStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = scaledSp(if (openBlock) style.baseSizeSp else style.codeSizeSp),
        color = style.codeTextColor,
        lineHeight = scaledSp(style.fixedLineHeightSp()),
        lineHeightStyle = markdownLineHeightStyle(),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    if (openBlock) {
        // Keep the open block visually stable while the fence is still growing:
        // no header, frame or background that appears/disappears mid-line.
        BasicText(text = code, style = codeStyle)
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(style.codeBackground),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            KText(
                language.ifBlank { "code" },
                color = style.mutedColor,
                style = KnoxTheme.typography.small,
            )
            KnoxIconButton(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = "Copy code",
                onClick = { onCopyCode(code) },
                tint = style.mutedColor,
                size = 34.dp,
                iconSize = 16.dp,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 2.dp),
        ) {
            BasicText(
                text = code,
                style = codeStyle,
            )
        }
    }
}

@Composable
private fun TableBlock(header: List<String>, rows: List<List<String>>, style: MarkdownStyle) {
    val columns = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(style.codeBackground),
    ) {
        TableRow(cells = header, columns = columns, style = style, header = true)
        rows.forEach { row ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(style.mutedColor.copy(alpha = 0.4f)))
            TableRow(cells = row, columns = columns, style = style, header = false)
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, columns: Int, style: MarkdownStyle, header: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        for (column in 0 until columns) {
            val cell = cells.getOrNull(column).orEmpty()
            KText(
                cell,
                color = if (header) style.textColor else style.mutedColor,
                style = baseTextStyle(style).copy(
                    fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                ),
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
        }
    }
}

/* ---------------------------------------------------------------- parsing */

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullet(val items: List<String>) : MdBlock
    data class Ordered(val items: List<Pair<Int, String>>) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

/** LRU cache of parsed Markdown blocks keyed by their exact source text. */
private object MarkdownBlockCache {
    private const val MAX_ENTRIES = 200
    private val entries = object : LinkedHashMap<String, List<MdBlock>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MdBlock>>?): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun get(source: String): List<MdBlock>? = entries[source]

    @Synchronized
    fun parseAndCache(source: String): List<MdBlock> {
        entries[source]?.let { return it }
        val parsed = if (source.isEmpty()) emptyList() else parseMarkdown(source)
        entries[source] = parsed
        return parsed
    }
}

private val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
private val bulletRegex = Regex("^([-*+])\\s+(.*)$")
private val orderedRegex = Regex("^(\\d+)[.)]\\s+(.*)$")
private val ruleRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")
private val separatorCellRegex = Regex("^:?-+:?$")

private fun parseMarkdown(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        when {
            trimmed.startsWith("```") -> {
                val language = trimmed.removePrefix("```").trim()
                val builder = StringBuilder()
                i++
                var firstLine = true
                while (i < lines.size && !isClosingFenceLine(lines[i])) {
                    if (!firstLine) builder.append('\n')
                    builder.append(lines[i])
                    firstLine = false
                    i++
                }
                if (i < lines.size) i++
                blocks.add(MdBlock.Code(language, builder.toString()))
            }

            trimmed.isEmpty() -> i++

            ruleRegex.matches(trimmed) -> {
                blocks.add(MdBlock.Rule)
                i++
            }

            headingRegex.matches(trimmed) -> {
                val match = headingRegex.matchEntire(trimmed)!!
                blocks.add(MdBlock.Heading(match.groupValues[1].length, match.groupValues[2].trim()))
                i++
            }

            trimmed.startsWith(">") -> {
                val builder = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    if (builder.isNotEmpty()) builder.append("\n")
                    builder.append(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                blocks.add(MdBlock.Quote(builder.toString()))
            }

            bulletRegex.matches(trimmed) -> {
                val items = mutableListOf<String>()
                while (i < lines.size && bulletRegex.matches(lines[i].trim())) {
                    items.add(bulletRegex.matchEntire(lines[i].trim())!!.groupValues[2].trim())
                    i++
                }
                blocks.add(MdBlock.Bullet(items))
            }

            orderedRegex.matches(trimmed) -> {
                val items = mutableListOf<Pair<Int, String>>()
                while (i < lines.size && orderedRegex.matches(lines[i].trim())) {
                    val match = orderedRegex.matchEntire(lines[i].trim())!!
                    val number = match.groupValues[1].toIntOrNull() ?: (items.size + 1)
                    items.add(number to match.groupValues[2].trim())
                    i++
                }
                blocks.add(MdBlock.Ordered(items))
            }

            trimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim()) -> {
                val header = splitTableRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().contains('|')) {
                    rows.add(splitTableRow(lines[i].trim()))
                    i++
                }
                blocks.add(MdBlock.Table(header, rows))
            }

            else -> {
                val builder = StringBuilder()
                while (i < lines.size) {
                    val line = lines[i].trim()
                    if (line.isEmpty() ||
                        line.startsWith("```") ||
                        headingRegex.matches(line) ||
                        bulletRegex.matches(line) ||
                        orderedRegex.matches(line) ||
                        ruleRegex.matches(line) ||
                        line.startsWith(">")
                    ) {
                        break
                    }
                    if (builder.isNotEmpty()) builder.append("\n")
                    builder.append(line)
                    i++
                }
                if (builder.isNotEmpty()) blocks.add(MdBlock.Paragraph(builder.toString()))
            }
        }
    }
    return blocks
}

private fun isClosingFenceLine(line: String): Boolean {
    val trimmed = line.trim()
    return trimmed.length >= 3 && trimmed.all { it == '`' }
}

private fun isTableSeparator(line: String): Boolean {
    val cells = splitTableRow(line)
    return cells.isNotEmpty() && cells.all { separatorCellRegex.matches(it) }
}

private fun splitTableRow(line: String): List<String> {
    var value = line.trim()
    if (value.startsWith("|")) value = value.substring(1)
    if (value.endsWith("|")) value = value.dropLast(1)
    return value.split("|").map { it.trim() }
}

private fun inlineAnnotated(text: String, style: MarkdownStyle): AnnotatedString {
    val builder = AnnotatedString.Builder()
    var index = 0
    while (index < text.length) {
        when {
            text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end > index) {
                    builder.styled(SpanStyle(fontWeight = FontWeight.Bold), text.substring(index + 2, end))
                    index = end + 2
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            text.startsWith("__", index) -> {
                val end = text.indexOf("__", index + 2)
                if (end > index) {
                    builder.styled(SpanStyle(fontWeight = FontWeight.Bold), text.substring(index + 2, end))
                    index = end + 2
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            text.startsWith("~~", index) -> {
                val end = text.indexOf("~~", index + 2)
                if (end > index) {
                    builder.styled(
                        SpanStyle(textDecoration = TextDecoration.LineThrough, color = style.mutedColor),
                        text.substring(index + 2, end),
                    )
                    index = end + 2
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            text.startsWith("`", index) -> {
                val end = text.indexOf("`", index + 1)
                if (end > index) {
                    builder.styled(
                        SpanStyle(fontFamily = FontFamily.Monospace, color = style.mutedColor),
                        text.substring(index + 1, end),
                    )
                    index = end + 1
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            text.startsWith("[", index) -> {
                val close = text.indexOf(']', index)
                val open = if (close in (index + 1) until text.length &&
                    close + 1 < text.length && text[close + 1] == '('
                ) {
                    text.indexOf(')', close)
                } else {
                    -1
                }
                if (close > index && open > close) {
                    builder.styled(
                        SpanStyle(color = style.linkColor, textDecoration = TextDecoration.Underline),
                        text.substring(index + 1, close),
                    )
                    index = open + 1
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            (text[index] == '*' || text[index] == '_') -> {
                val marker = text[index]
                val end = text.indexOf(marker, index + 1)
                if (end > index) {
                    builder.styled(SpanStyle(fontStyle = FontStyle.Italic), text.substring(index + 1, end))
                    index = end + 1
                } else {
                    builder.append(text[index])
                    index++
                }
            }

            else -> {
                builder.append(text[index])
                index++
            }
        }
    }
    return builder.toAnnotatedString()
}

private fun AnnotatedString.Builder.styled(style: SpanStyle, text: String) {
    pushStyle(style)
    append(text)
    pop()
}
