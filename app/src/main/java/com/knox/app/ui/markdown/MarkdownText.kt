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
import com.knox.app.ui.theme.KnoxColors
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp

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

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    onCopyCode: (String) -> Unit = {},
) {
    val colors = KnoxTheme.colors
    val typo = KnoxTheme.typography
    val blocks = remember(markdown) { parseMarkdown(markdown) }

    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(10.dp))
            when (block) {
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 22f
                        2 -> 20f
                        3 -> 18f
                        else -> 16f
                    }
                    RichInline(
                        text = block.text,
                        style = typo.body.copy(fontSize = scaledSp(size), fontWeight = FontWeight.Bold),
                    )
                }

                is MdBlock.Paragraph -> RichInline(text = block.text, style = typo.body)

                is MdBlock.Bullet -> Column {
                    block.items.forEach { item ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            KText("•", color = colors.textSecondary, style = typo.body)
                            Spacer(Modifier.width(10.dp))
                            RichInline(text = item, style = typo.body, modifier = Modifier.weight(1f))
                        }
                    }
                }

                is MdBlock.Ordered -> Column {
                    block.items.forEach { (number, item) ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            KText("$number.", color = colors.textSecondary, style = typo.body)
                            Spacer(Modifier.width(10.dp))
                            RichInline(text = item, style = typo.body, modifier = Modifier.weight(1f))
                        }
                    }
                }

                is MdBlock.Code -> CodeBlock(block.language, block.code, onCopyCode)

                is MdBlock.Quote -> Row(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(48.dp)
                            .background(colors.border),
                    )
                    Spacer(Modifier.width(12.dp))
                    RichInline(
                        text = block.text,
                        style = typo.body,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }

                is MdBlock.Table -> TableBlock(block.header, block.rows)

                MdBlock.Rule -> Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.border),
                )
            }
        }
    }
}

@Composable
private fun RichInline(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = KnoxTheme.colors.textPrimary,
) {
    val colors = KnoxTheme.colors
    val annotated = remember(text, color) { inlineAnnotated(text, colors) }
    BasicText(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
    )
}

@Composable
private fun CodeBlock(language: String, code: String, onCopyCode: (String) -> Unit) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.codeBackground),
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
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
            )
            KnoxIconButton(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = "Copy code",
                onClick = { onCopyCode(code) },
                tint = colors.textSecondary,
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
                style = KnoxTheme.typography.code.copy(color = colors.textPrimary),
            )
        }
    }
}

@Composable
private fun TableBlock(header: List<String>, rows: List<List<String>>) {
    val colors = KnoxTheme.colors
    val columns = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.codeBackground),
    ) {
        TableRow(cells = header, columns = columns, header = true)
        rows.forEach { row ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
            TableRow(cells = row, columns = columns, header = false)
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, columns: Int, header: Boolean) {
    val colors = KnoxTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        for (column in 0 until columns) {
            val cell = cells.getOrNull(column).orEmpty()
            KText(
                cell,
                color = if (header) colors.textPrimary else colors.textSecondary,
                style = if (header) {
                    KnoxTheme.typography.body.copy(fontWeight = FontWeight.Bold)
                } else {
                    KnoxTheme.typography.body
                },
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
        }
    }
}

/* ----------------------------------------------------------------- parse */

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

/* ---------------------------------------------------------------- inline */

private fun inlineAnnotated(text: String, colors: KnoxColors): AnnotatedString {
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
                        SpanStyle(textDecoration = TextDecoration.LineThrough, color = colors.textSecondary),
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
                        SpanStyle(fontFamily = FontFamily.Monospace, background = colors.codeBackground),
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
                        SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline),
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
