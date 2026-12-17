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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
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
        mutedColor = reasoningColor,
        baseSizeSp = 15f,
        headingSizesSp = listOf(17f, 16.5f, 16f, 15.5f),
        headingWeight = FontWeight.SemiBold,
        codeTextColor = reasoningColor,
        codeBackground = Color(0xFF1C1C1C),
        codeSizeSp = 14f,
        linkColor = colors.accent,
    )
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: MarkdownStyle? = null,
    streaming: Boolean = false,
    onCopyCode: (String) -> Unit = {},
) {
    val effective = style ?: answerMarkdownStyle()
    if (!streaming) {
        val blocks = remember(markdown) {
            if (markdown.isEmpty()) emptyList() else parseMarkdown(markdown)
        }
        Column(modifier) {
            blocks.forEachIndexed { index, block ->
                key(index) {
                    if (index > 0) Spacer(Modifier.height(10.dp))
                    RenderMdBlock(block, effective, onCopyCode)
                }
            }
        }
        return
    }
    val splitter = remember { IncrementalMarkdownSplitter() }
    val sources = remember(markdown) { splitter.update(markdown) }
    Column(modifier) {
        sources.forEachIndexed { index, source ->
            key(index) {
                if (index > 0) Spacer(Modifier.height(10.dp))
                MarkdownBlockView(source, effective, onCopyCode)
            }
        }
    }
}

/**
 * Renders one block source. Closed blocks come from the block-text LRU cache;
 * a cache miss (the growing last block, or a block seen for the first time) is
 * parsed off the main thread with `produceState` + `Dispatchers.Default`.
 */
@Composable
internal fun MarkdownBlockView(
    source: String,
    style: MarkdownStyle,
    onCopyCode: (String) -> Unit,
) {
    val cached = MarkdownBlockCache.get(source)
    if (cached != null) {
        RenderBlocks(cached, style, onCopyCode)
        return
    }
    val parsed by produceState<List<MdBlock>?>(initialValue = null, key1 = source) {
        value = withContext(Dispatchers.Default) { MarkdownBlockCache.parseAndCache(source) }
    }
    val blocks = parsed
    if (blocks != null) RenderBlocks(blocks, style, onCopyCode)
}

@Composable
private fun RenderBlocks(
    blocks: List<MdBlock>,
    style: MarkdownStyle,
    onCopyCode: (String) -> Unit,
) {
    blocks.forEachIndexed { index, block ->
        key(index) {
            if (index > 0) Spacer(Modifier.height(10.dp))
            RenderMdBlock(block, style, onCopyCode)
        }
    }
}

@Composable
private fun RenderMdBlock(
    block: MdBlock,
    effective: MarkdownStyle,
    onCopyCode: (String) -> Unit,
) {
    when (block) {
        is MdBlock.Heading -> {
            val size = effective.headingSizesSp.getOrElse(block.level - 1) { effective.baseSizeSp }
            RichInline(
                text = block.text,
                style = baseTextStyle(effective).copy(fontSize = scaledSp(size), fontWeight = effective.headingWeight),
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

        is MdBlock.Code -> CodeBlock(block.language, block.code, effective, onCopyCode)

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
private fun baseTextStyle(style: MarkdownStyle): TextStyle =
    KnoxTheme.typography.body.copy(fontSize = scaledSp(style.baseSizeSp), color = style.textColor)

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
private fun CodeBlock(language: String, code: String, style: MarkdownStyle, onCopyCode: (String) -> Unit) {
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
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = scaledSp(style.codeSizeSp),
                    color = style.codeTextColor,
                ),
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
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    builder.append(lines[i])
                    builder.append("\n")
                    i++
                }
                if (i < lines.size) i++
                blocks.add(MdBlock.Code(language, builder.toString().trimEnd('\n')))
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
                        SpanStyle(fontFamily = FontFamily.Monospace, background = style.codeBackground),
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
                val open = if (close in (index + 1) until text.length && close + 1 < text.length && text[close + 1] == '(') {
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
