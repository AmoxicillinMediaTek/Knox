package com.knox.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Hoisted styles for the streaming thinking tail. Built once per theme/font
 * scale in the composable and reused for every line and flush.
 */
data class ThinkingStyleSpec(
    val baseStyle: TextStyle,
    val boldStyle: SpanStyle,
    val italicStyle: SpanStyle,
    val codeStyle: SpanStyle,
    val headingStyle: SpanStyle,
    val quoteStyle: SpanStyle,
    val linkStyle: SpanStyle,
    val monoStyle: SpanStyle,
    val headingRegex: Regex,
)

/**
 * Pure line styled for the streaming thinking tail.
 *
 * Complete lines are styled once when their newline arrives and cached; only
 * the still-open last line is restyled. Fence state is tracked per line.
 * Every applied span changes weight/style/color/family only, never font size
 * or line height, so appended text can only grow the layout. Unclosed markers
 * stay literal. The rendered window is the last [MAX_TAIL_CHARS] characters
 * cut at a line start, always including the open line.
 */
class StreamingThinkingStyler(private val spec: ThinkingStyleSpec) {
    private var source = ""
    private val completeStyled = ArrayList<AnnotatedString>()
    private val completeLengths = ArrayList<Int>()
    private val openLine = StringBuilder()
    private var fenceOpen = false

    fun styled(reasoning: String): AnnotatedString {
        if (reasoning != source) {
            if (!reasoning.startsWith(source)) {
                completeStyled.clear()
                completeLengths.clear()
                openLine.setLength(0)
                fenceOpen = false
                source = ""
            }
            val start = source.length
            source = reasoning
            for (i in start until reasoning.length) {
                val ch = reasoning[i]
                if (ch == '\n') {
                    val raw = openLine.toString()
                    completeStyled.add(styleCompletedLine(raw))
                    completeLengths.add(raw.length)
                    openLine.setLength(0)
                } else {
                    openLine.append(ch)
                }
            }
        }
        val openText = openLine.toString()
        val openFence = fenceForOpen(openText)
        val openStyled = when {
            openText.isEmpty() -> AnnotatedString("")
            openText.length > MAX_TAIL_CHARS -> styleSingleLine(
                openText.substring(openText.length - MAX_TAIL_CHARS),
                openFence,
            )
            else -> styleSingleLine(openText, openFence)
        }
        val openBudget = minOf(openText.length, MAX_TAIL_CHARS)
        var total = openBudget
        var startIndex = completeStyled.size
        var index = completeStyled.lastIndex
        while (index >= 0) {
            val add = completeLengths[index] + 1
            if (total + add > MAX_TAIL_CHARS) break
            total += add
            startIndex = index
            index--
        }
        // Never render an empty tail when there is cached text: if the last
        // completed line alone is larger than the window and the open line is
        // empty, keep that line (it is bottom-aligned and clipped by maxHeight).
        if (startIndex == completeStyled.size && openText.isEmpty() &&
            completeStyled.isNotEmpty()
        ) {
            startIndex = completeStyled.lastIndex
        }
        val builder = AnnotatedString.Builder()
        var written = 0
        for (i in startIndex until completeStyled.size) {
            if (written > 0) builder.append('\n')
            builder.append(completeStyled[i])
            written++
        }
        if (openText.isNotEmpty()) {
            if (written > 0) builder.append('\n')
            builder.append(openStyled)
        }
        return builder.toAnnotatedString()
    }

    private fun fenceForOpen(openText: String): Boolean {
        if (fenceOpen) return true
        val trimmed = openText.trimStart()
        return trimmed.startsWith("```")
    }

    private fun styleCompletedLine(raw: String): AnnotatedString {
        val trimmed = raw.trim()
        val marker = if (fenceOpen) {
            trimmed.length >= 3 && trimmed.all { it == '`' }
        } else {
            trimmed.startsWith("```")
        }
        val inFence = fenceOpen || marker
        val styled = styleSingleLine(raw, inFence)
        if (marker) fenceOpen = !fenceOpen
        return styled
    }

    private fun styleSingleLine(raw: String, fence: Boolean): AnnotatedString {
        if (fence) {
            val builder = AnnotatedString.Builder()
            builder.pushStyle(spec.monoStyle)
            builder.append(raw)
            builder.pop()
            return builder.toAnnotatedString()
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return AnnotatedString(raw)
        // Tables and other unsupported structures stay plain.
        if (trimmed.contains('|')) return AnnotatedString(raw)

        val heading = spec.headingRegex.matchEntire(trimmed)
        if (heading != null) {
            val leadingLength = raw.length - raw.trimStart().length
            val leading = raw.substring(0, leadingLength)
            return buildInlineLine(
                text = leading + heading.groupValues[2],
                heading = true,
                quote = false,
            )
        }

        val leadingLength = raw.length - raw.trimStart().length
        val withoutIndent = raw.substring(leadingLength)
        if (withoutIndent.startsWith("- ") || withoutIndent.startsWith("* ")) {
            val builder = AnnotatedString.Builder()
            builder.append(raw.substring(0, leadingLength))
            builder.append("• ")
            appendInline(builder, withoutIndent, 2, withoutIndent.length)
            return builder.toAnnotatedString()
        }

        if (withoutIndent.startsWith(">")) {
            return buildInlineLine(raw, heading = false, quote = true)
        }

        return buildInlineLine(raw, heading = false, quote = false)
    }

    private fun buildInlineLine(text: String, heading: Boolean, quote: Boolean): AnnotatedString {
        val builder = AnnotatedString.Builder()
        if (heading) builder.pushStyle(spec.headingStyle)
        if (quote) builder.pushStyle(spec.quoteStyle)
        appendInline(builder, text, 0, text.length)
        if (quote) builder.pop()
        if (heading) builder.pop()
        return builder.toAnnotatedString()
    }

    private fun appendInline(builder: AnnotatedString.Builder, text: String, start: Int, end: Int) {
        var i = start
        while (i < end) {
            if (i + 1 < end && text.startsWith("**", i)) {
                val close = findDouble(text, i + 2, end, '*')
                if (close >= 0) {
                    builder.pushStyle(spec.boldStyle)
                    appendInline(builder, text, i + 2, close)
                    builder.pop()
                    i = close + 2
                    continue
                }
            }
            if (i + 1 < end && text.startsWith("__", i)) {
                val close = findDouble(text, i + 2, end, '_')
                if (close >= 0) {
                    builder.pushStyle(spec.boldStyle)
                    appendInline(builder, text, i + 2, close)
                    builder.pop()
                    i = close + 2
                    continue
                }
            }
            val ch = text[i]
            if (ch == '*' || ch == '_') {
                val close = findSingle(text, i + 1, end, ch)
                if (close > i + 1) {
                    builder.pushStyle(spec.italicStyle)
                    appendInline(builder, text, i + 1, close)
                    builder.pop()
                    i = close + 1
                    continue
                }
            }
            if (ch == '`') {
                val close = findChar(text, i + 1, end, '`')
                if (close >= 0) {
                    builder.pushStyle(spec.codeStyle)
                    builder.append(text, i + 1, close)
                    builder.pop()
                    i = close + 1
                    continue
                }
            }
            if (ch == '[') {
                val closeBracket = findChar(text, i + 1, end, ']')
                if (closeBracket >= 0 &&
                    closeBracket + 1 < end &&
                    text[closeBracket + 1] == '('
                ) {
                    val closeParen = findChar(text, closeBracket + 2, end, ')')
                    if (closeParen >= 0) {
                        builder.pushStyle(spec.linkStyle)
                        appendInline(builder, text, i + 1, closeBracket)
                        builder.pop()
                        i = closeParen + 1
                        continue
                    }
                }
            }
            builder.append(ch)
            i++
        }
    }

    private fun findDouble(text: String, from: Int, end: Int, marker: Char): Int {
        var i = from
        while (i + 1 < end) {
            if (text[i] == marker && text[i + 1] == marker) return i
            i++
        }
        return -1
    }

    private fun findSingle(text: String, from: Int, end: Int, marker: Char): Int {
        var i = from
        while (i < end) {
            if (text[i] == marker) {
                if (i + 1 < end && text[i + 1] == marker) {
                    i += 2
                    continue
                }
                return i
            }
            i++
        }
        return -1
    }

    private fun findChar(text: String, from: Int, end: Int, target: Char): Int {
        var i = from
        while (i < end) {
            if (text[i] == target) return i
            i++
        }
        return -1
    }

    companion object {
        const val MAX_TAIL_CHARS = 6_000

        fun defaultSpec(baseStyle: TextStyle, textColor: androidx.compose.ui.graphics.Color, codeColor: androidx.compose.ui.graphics.Color, linkColor: androidx.compose.ui.graphics.Color): ThinkingStyleSpec {
            val quoteColor = textColor.copy(alpha = 0.72f)
            return ThinkingStyleSpec(
                baseStyle = baseStyle,
                boldStyle = SpanStyle(fontWeight = FontWeight.Bold),
                italicStyle = SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                codeStyle = SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor),
                headingStyle = SpanStyle(fontWeight = FontWeight.SemiBold),
                quoteStyle = SpanStyle(color = quoteColor),
                linkStyle = SpanStyle(color = linkColor),
                monoStyle = SpanStyle(fontFamily = FontFamily.Monospace),
                headingRegex = Regex("^(#{1,6})\\s+(.*)$"),
            )
        }
    }
}
