package com.knox.app.ui.markdown

import android.util.Log
import androidx.compose.runtime.Immutable

/**
 * One top-level markdown block with a stable, monotonically increasing id.
 * Finished blocks never change text or id; only the last (open) block may grow
 * while text streams in.
 */
@Immutable
data class MarkdownBlock(
    val id: Int,
    val source: String,
    val open: Boolean,
)

/**
 * Pure, incremental Markdown block splitter.
 *
 * Block boundaries only move forward:
 * - Blank lines never finish a block immediately. The next non-blank line
 *   decides whether it continues the block (list item, indented continuation,
 *   table row) or starts a new one.
 * - Finished blocks are immutable and keep their id.
 * - An open fence stays one block until its closing fence line arrives.
 * - The last block is open while streaming; its source grows prefix-stably.
 *
 * Input is expected to be prefix-stable. If a new text does not start with the
 * previous one, a warning is logged once and the splitter rescans from scratch
 * with fresh ids (never reusing finished ids).
 */
class IncrementalMarkdownSplitter {
    private var source = ""
    private var nextId = 0
    private var loggedNonPrefix = false

    private val finished = mutableListOf<MarkdownBlock>()
    private var openId = -1
    private var openKind = KIND_NONE
    private val openBuilder = StringBuilder()
    private val pendingBlank = StringBuilder()
    private val partialLine = StringBuilder()
    private var fenceLines = 0

    fun update(markdown: String, streaming: Boolean = true): List<MarkdownBlock> {
        if (markdown != source) {
            val previous = source
            if (previous.isNotEmpty() && !markdown.startsWith(previous)) {
                if (!loggedNonPrefix) {
                    loggedNonPrefix = true
                    Log.w(
                        TAG,
                        "Streaming markdown is not prefix-stable " +
                            "(old=${previous.length}, new=${markdown.length}); rescanning",
                    )
                }
                resetBlocks()
                source = markdown
                appendDelta(markdown)
            } else {
                val delta = markdown.substring(previous.length)
                source = markdown
                appendDelta(delta)
            }
        }
        return currentBlocks(streaming)
    }

    private fun resetBlocks() {
        finished.clear()
        openId = -1
        openKind = KIND_NONE
        openBuilder.setLength(0)
        pendingBlank.setLength(0)
        partialLine.setLength(0)
        fenceLines = 0
    }

    private fun appendDelta(delta: String) {
        for (i in delta.indices) {
            val ch = delta[i]
            if (ch == '\n') {
                val line = partialLine.toString()
                partialLine.setLength(0)
                processCompletedLine(line)
            } else {
                partialLine.append(ch)
                if (openId == -1 && ch != ' ' && ch != '\t' && ch != '\r') {
                    openId = nextId++
                    openKind = KIND_NONE
                    openBuilder.setLength(0)
                    pendingBlank.setLength(0)
                    fenceLines = 0
                }
            }
        }
    }

    private fun processCompletedLine(rawLine: String) {
        val trimmed = rawLine.trim()
        val lineWithNewline = rawLine + "\n"
        if (openId != -1 && openKind == KIND_FENCE) {
            openBuilder.append(lineWithNewline)
            fenceLines++
            if (fenceLines > 1 && isClosingFence(trimmed)) finishOpen()
            return
        }
        if (trimmed.isEmpty()) {
            // Keep blank lines pending until the next non-blank line decides
            // whether the open block continues.
            if (openId != -1) pendingBlank.append(lineWithNewline)
            return
        }
        if (openId == -1) {
            startNewBlock(trimmed, lineWithNewline)
            return
        }
        if (openKind == KIND_NONE) {
            classifyAndAppendFirst(trimmed, lineWithNewline)
            return
        }
        val hadBlank = pendingBlank.isNotEmpty()
        if (shouldContinue(openKind, rawLine, trimmed, hadBlank)) {
            if (hadBlank) {
                openBuilder.append(pendingBlank)
                pendingBlank.setLength(0)
            }
            openBuilder.append(lineWithNewline)
            transitionAfterAppend(trimmed)
        } else {
            finishOpen()
            startNewBlock(trimmed, lineWithNewline)
        }
    }

    private fun startNewBlock(trimmed: String, lineWithNewline: String) {
        if (openId == -1) openId = nextId++
        openKind = KIND_NONE
        openBuilder.setLength(0)
        pendingBlank.setLength(0)
        fenceLines = 0
        classifyAndAppendFirst(trimmed, lineWithNewline)
    }

    private fun classifyAndAppendFirst(trimmed: String, lineWithNewline: String) {
        openBuilder.append(lineWithNewline)
        when {
            trimmed.startsWith("```") -> {
                openKind = KIND_FENCE
                fenceLines = 1
            }

            ruleRegex.matches(trimmed) || headingRegex.matches(trimmed) -> {
                openKind = KIND_SINGLE
                finishOpen()
            }

            bulletRegex.matches(trimmed) -> openKind = KIND_BULLET
            orderedRegex.matches(trimmed) -> openKind = KIND_ORDERED
            trimmed.startsWith(">") -> openKind = KIND_QUOTE
            trimmed.contains('|') -> openKind = KIND_PIPE_FIRST
            else -> openKind = KIND_PARAGRAPH
        }
    }

    private fun shouldContinue(
        kind: Int,
        rawLine: String,
        trimmed: String,
        hadBlank: Boolean,
    ): Boolean = when (kind) {
        KIND_BULLET -> bulletRegex.matches(trimmed) || isIndented(rawLine)
        KIND_ORDERED -> orderedRegex.matches(trimmed) || isIndented(rawLine)
        KIND_QUOTE -> trimmed.startsWith(">") || isIndented(rawLine)
        KIND_TABLE -> trimmed.contains('|')
        KIND_PIPE_FIRST -> when {
            isTableSeparator(trimmed) -> true
            isSpecialStart(trimmed) -> false
            hadBlank -> trimmed.contains('|') || isIndented(rawLine)
            else -> true
        }

        KIND_PARAGRAPH -> when {
            isIndented(rawLine) -> true
            isSpecialStart(trimmed) -> false
            hadBlank -> false
            else -> true
        }

        else -> false
    }

    private fun transitionAfterAppend(trimmed: String) {
        if (openKind == KIND_PIPE_FIRST) {
            openKind = if (isTableSeparator(trimmed)) KIND_TABLE else KIND_PARAGRAPH
        }
    }

    private fun finishOpen() {
        if (openId == -1) return
        val text = openBuilder.toString()
        if (text.isNotEmpty()) {
            finished.add(MarkdownBlock(openId, text, open = false))
        }
        openId = -1
        openKind = KIND_NONE
        openBuilder.setLength(0)
        pendingBlank.setLength(0)
        fenceLines = 0
    }

    private fun currentBlocks(streaming: Boolean): List<MarkdownBlock> {
        val result = ArrayList<MarkdownBlock>(finished.size + 1)
        result.addAll(finished)
        if (openId != -1) {
            val includePartial = partialLine.isNotEmpty() &&
                (openKind == KIND_FENCE || partialLine.any { !it.isWhitespace() })
            val sourceText = buildString {
                append(openBuilder)
                if (includePartial) {
                    if (pendingBlank.isNotEmpty()) append(pendingBlank)
                    append(partialLine)
                }
            }
            if (sourceText.isNotEmpty()) {
                result.add(MarkdownBlock(openId, sourceText, open = streaming))
            }
        }
        return result
    }

    private fun isIndented(rawLine: String): Boolean =
        rawLine.isNotEmpty() && (rawLine[0] == ' ' || rawLine[0] == '\t')

    private fun isSpecialStart(trimmed: String): Boolean =
        trimmed.startsWith("```") ||
            ruleRegex.matches(trimmed) ||
            headingRegex.matches(trimmed) ||
            bulletRegex.matches(trimmed) ||
            orderedRegex.matches(trimmed) ||
            trimmed.startsWith(">")

    private fun isClosingFence(trimmed: String): Boolean =
        trimmed.length >= 3 && trimmed.all { it == '`' }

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

    private companion object {
        const val TAG = "IncrementalMarkdown"
        const val KIND_NONE = 0
        const val KIND_FENCE = 1
        const val KIND_BULLET = 2
        const val KIND_ORDERED = 3
        const val KIND_QUOTE = 4
        const val KIND_PIPE_FIRST = 5
        const val KIND_TABLE = 6
        const val KIND_PARAGRAPH = 7
        const val KIND_SINGLE = 8

        val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
        val bulletRegex = Regex("^([-*+])\\s+(.*)$")
        val orderedRegex = Regex("^(\\d+)[.)]\\s+(.*)$")
        val ruleRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")
        val separatorCellRegex = Regex("^:?-+:?$")
    }
}
