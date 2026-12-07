package com.knox.app.util

/**
 * The single place that turns streamed model output into a reasoning buffer and
 * an answer buffer.
 *
 * - `reasoning_content` / `reasoning` deltas are reasoning.
 * - `<think>...</think>` blocks inside `content` are ALWAYS removed from the
 *   answer. They become reasoning only when the model did not stream native
 *   reasoning; otherwise the in-content block is discarded.
 *
 * It is used both while streaming (fed chunk by chunk) and at render time for
 * messages already saved in Room (via [splitStored]).
 */
class ThinkingParser {

    private val answer = StringBuilder()
    private val nativeReasoning = StringBuilder()
    private val inlineReasoning = StringBuilder()
    private val tail = StringBuilder()
    private var inThink = false
    private var finished = false

    /** A delta from `reasoning_content` or `reasoning`. */
    fun addReasoningDelta(text: String) {
        if (text.isNotEmpty()) nativeReasoning.append(text)
    }

    /** A `content` delta, which may contain `<think>` blocks. */
    fun addContentDelta(text: String) {
        if (text.isEmpty()) return
        tail.append(text)
        drain()
    }

    /** Flush any held-back text. Call once when the stream ends or is stopped. */
    fun finish() {
        if (finished) return
        finished = true
        if (tail.isNotEmpty()) {
            if (inThink) inlineReasoning.append(tail) else answer.append(tail)
            tail.clear()
        }
    }

    val hasNativeReasoning: Boolean get() = nativeReasoning.isNotEmpty()

    val hadAnyReasoning: Boolean get() = nativeReasoning.isNotEmpty() || inlineReasoning.isNotEmpty()

    /** Reasoning for display: native if present, otherwise the in-content block. */
    fun reasoningText(): String {
        val raw = if (nativeReasoning.isNotEmpty()) nativeReasoning.toString() else inlineReasoning.toString()
        // A literal <think> tag must never reach the renderer.
        return if (raw.contains("<think>", ignoreCase = true) || raw.contains("</think>", ignoreCase = true)) {
            THINK_TAG_REGEX.replace(raw, "")
        } else {
            raw
        }
    }

    /** Answer with `<think>` blocks removed and leading blank lines trimmed. */
    fun answerText(): String = answer.toString().trimStart('\n', '\r', ' ', '\t')

    private fun drain() {
        while (true) {
            if (!inThink) {
                val open = indexOfToken(tail, OPEN)
                val close = indexOfToken(tail, CLOSE)
                when {
                    open == -1 && close == -1 -> {
                        emitTail(answer, holdBack(tail, OPEN, CLOSE))
                        return
                    }

                    close == -1 || (open != -1 && open < close) -> {
                        answer.append(tail, 0, open)
                        tail.delete(0, open + OPEN.length)
                        inThink = true
                    }

                    else -> {
                        // A stray closing tag before any opening tag: drop it.
                        answer.append(tail, 0, close)
                        tail.delete(0, close + CLOSE.length)
                    }
                }
            } else {
                val close = indexOfToken(tail, CLOSE)
                if (close >= 0) {
                    inlineReasoning.append(tail, 0, close)
                    tail.delete(0, close + CLOSE.length)
                    inThink = false
                } else {
                    emitTail(inlineReasoning, holdBack(tail, CLOSE))
                    return
                }
            }
        }
    }

    private fun emitTail(target: StringBuilder, holdBack: Int) {
        val emit = tail.length - holdBack
        if (emit > 0) {
            target.append(tail, 0, emit)
            tail.delete(0, emit)
        }
    }

    /** Longest suffix of [text] that is a prefix of one of [tokens]. */
    private fun holdBack(text: StringBuilder, vararg tokens: String): Int {
        val maxHold = (tokens.maxOf { it.length } - 1).coerceAtLeast(0)
        val limit = minOf(maxHold, text.length)
        for (len in limit downTo 1) {
            val start = text.length - len
            if (tokens.any { suffixMatchesPrefix(text, start, len, it) }) return len
        }
        return 0
    }

    private fun indexOfToken(text: StringBuilder, token: String): Int {
        val last = text.length - token.length
        if (last < 0) return -1
        for (i in 0..last) {
            if (matchesAt(text, i, token)) return i
        }
        return -1
    }

    private fun matchesAt(text: CharSequence, start: Int, token: String): Boolean {
        for (j in token.indices) {
            if (text[start + j].lowercaseChar() != token[j].lowercaseChar()) return false
        }
        return true
    }

    private fun suffixMatchesPrefix(text: CharSequence, start: Int, length: Int, token: String): Boolean {
        for (j in 0 until length) {
            if (text[start + j].lowercaseChar() != token[j].lowercaseChar()) return false
        }
        return true
    }

    companion object {
        private const val OPEN = "<think>"
        private const val CLOSE = "</think>"
        private val THINK_TAG_REGEX = Regex("(?i)</?think>")

        /**
         * Whole-string split for messages loaded from Room: returns
         * (reasoning, answer).
         */
        fun splitStored(content: String, nativeReasoning: String?): Pair<String, String> {
            val parser = ThinkingParser()
            if (!nativeReasoning.isNullOrBlank()) parser.addReasoningDelta(nativeReasoning)
            parser.addContentDelta(content)
            parser.finish()
            return parser.reasoningText() to parser.answerText()
        }
    }
}