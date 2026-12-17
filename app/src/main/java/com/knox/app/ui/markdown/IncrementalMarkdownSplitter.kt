package com.knox.app.ui.markdown

/**
 * Pure, incremental Markdown block splitter. Blocks are separated at blank
 * lines outside fences and at block-type transitions; a open fence, table,
 * list or paragraph is never split. The last (still growing) block is always
 * returned as the final item; completed blocks keep their exact source text so
 * a block-text cache can reuse their parsed result.
 *
 * Passing text whose prefix changed rescans from the start.
 */
class IncrementalMarkdownSplitter {
    private var source = ""
    private var partialTail = ""
    private val stable = mutableListOf<String>()
    private val builder = StringBuilder()
    private var kind = KIND_NONE

    fun update(markdown: String): List<String> {
        if (markdown != source) {
            if (markdown.startsWith(source)) {
                val delta = markdown.substring(source.length)
                source = markdown
                processDelta(delta)
            } else {
                reset()
                source = markdown
                processDelta(markdown)
            }
        }
        return currentBlocks()
    }

    private fun reset() {
        stable.clear()
        builder.setLength(0)
        partialTail = ""
        kind = KIND_NONE
    }

    private fun processDelta(delta: String) {
        if (delta.isEmpty()) return
        val combined = partialTail + delta
        var start = 0
        var newline = combined.indexOf('\n', start)
        while (newline >= 0) {
            var line = combined.substring(start, newline)
            if (line.endsWith("\r")) line = line.dropLast(1)
            processLine(line)
            start = newline + 1
            newline = combined.indexOf('\n', start)
        }
        partialTail = combined.substring(start)
    }

    private fun processLine(line: String) {
        val trimmed = line.trim()
        if (kind == KIND_FENCE) {
            appendLine(line)
            if (trimmed.startsWith("```")) emit()
            return
        }
        if (trimmed.isEmpty()) {
            if (kind != KIND_NONE) emit()
            return
        }
        if (kind == KIND_NONE) {
            startBlock(line, trimmed)
            return
        }
        when (kind) {
            KIND_BULLET -> {
                if (bulletRegex.matches(trimmed)) appendLine(line) else restartWith(line, trimmed)
            }

            KIND_ORDERED -> {
                if (orderedRegex.matches(trimmed)) appendLine(line) else restartWith(line, trimmed)
            }

            KIND_QUOTE -> {
                if (trimmed.startsWith(">")) appendLine(line) else restartWith(line, trimmed)
            }

            KIND_PIPE_FIRST -> {
                when {
                    isTableSeparator(trimmed) -> {
                        appendLine(line)
                        kind = KIND_TABLE
                    }

                    isSpecialStart(trimmed) -> restartWith(line, trimmed)
                    else -> {
                        appendLine(line)
                        kind = KIND_PARAGRAPH
                    }
                }
            }

            KIND_TABLE -> {
                if (trimmed.contains('|')) appendLine(line) else restartWith(line, trimmed)
            }

            KIND_PARAGRAPH -> {
                if (isSpecialStart(trimmed)) restartWith(line, trimmed) else appendLine(line)
            }

            else -> appendLine(line)
        }
    }

    private fun restartWith(line: String, trimmed: String) {
        emit()
        startBlock(line, trimmed)
    }

    private fun startBlock(line: String, trimmed: String) {
        when {
            trimmed.startsWith("```") -> {
                appendLine(line)
                kind = KIND_FENCE
            }

            ruleRegex.matches(trimmed) || headingRegex.matches(trimmed) -> {
                builder.append(line)
                emit()
            }

            bulletRegex.matches(trimmed) -> {
                appendLine(line)
                kind = KIND_BULLET
            }

            orderedRegex.matches(trimmed) -> {
                appendLine(line)
                kind = KIND_ORDERED
            }

            trimmed.startsWith(">") -> {
                appendLine(line)
                kind = KIND_QUOTE
            }

            trimmed.contains('|') -> {
                appendLine(line)
                kind = KIND_PIPE_FIRST
            }

            else -> {
                appendLine(line)
                kind = KIND_PARAGRAPH
            }
        }
    }

    private fun appendLine(line: String) {
        builder.append(line).append('\n')
    }

    private fun emit() {
        val text = builder.toString().trimEnd('\n')
        if (text.isNotEmpty()) stable.add(text)
        builder.setLength(0)
        kind = KIND_NONE
    }

    private fun currentBlocks(): List<String> {
        val open = (builder.toString() + partialTail).trimEnd('\n')
        if (open.isEmpty()) return stable.toList()
        val result = ArrayList<String>(stable.size + 1)
        result.addAll(stable)
        result.add(open)
        return result
    }

    private fun isSpecialStart(trimmed: String): Boolean =
        trimmed.startsWith("```") ||
            ruleRegex.matches(trimmed) ||
            headingRegex.matches(trimmed) ||
            bulletRegex.matches(trimmed) ||
            orderedRegex.matches(trimmed) ||
            trimmed.startsWith(">")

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
        const val KIND_NONE = 0
        const val KIND_FENCE = 1
        const val KIND_BULLET = 2
        const val KIND_ORDERED = 3
        const val KIND_QUOTE = 4
        const val KIND_PIPE_FIRST = 5
        const val KIND_TABLE = 6
        const val KIND_PARAGRAPH = 7

        val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
        val bulletRegex = Regex("^([-*+])\\s+(.*)$")
        val orderedRegex = Regex("^(\\d+)[.)]\\s+(.*)$")
        val ruleRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")
        val separatorCellRegex = Regex("^:?-+:?$")
    }
}
