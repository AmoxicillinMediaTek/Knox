package com.knox.app.util

/**
 * The single place that turns streamed model output into reasoning, answer and
 * (text-style) tool-call buffers.
 *
 * - `reasoning_content` / `reasoning` deltas are reasoning.
 * - ` thinking...</think>` blocks inside content are always removed from the answer.
 * - `<tool_call>...</tool_call>` blocks are removed from the answer and exposed via
 *   [toolCallBlocks] (fallback for gateways that do not send native tool calls).
 * - Partial tags are held back while streaming.
 */
class ThinkingParser {

    private val answer = StringBuilder()
    private val nativeReasoning = StringBuilder()
    private val inlineReasoning = StringBuilder()
    private val toolCallBuffer = StringBuilder()
    private val toolCallBlocks = mutableListOf<String>()
    private val tail = StringBuilder()
    private var inThink = false
    private var inToolCall = false
    private var finished = false

    fun addReasoningDelta(text: String) {
        if (text.isNotEmpty()) nativeReasoning.append(text)
    }

    fun addContentDelta(text: String) {
        if (text.isEmpty()) return
        tail.append(text)
        drain()
    }

    fun finish() {
        if (finished) return
        finished = true
        if (tail.isNotEmpty()) {
            when {
                inThink -> inlineReasoning.append(tail)
                inToolCall -> Unit // Unclosed text tool call: drop it.
                else -> answer.append(tail)
            }
            tail.clear()
        }
    }

    val hasNativeReasoning: Boolean get() = nativeReasoning.isNotEmpty()

    val hadAnyReasoning: Boolean get() = nativeReasoning.isNotEmpty() || inlineReasoning.isNotEmpty()

    /** Valid `<tool_call>` JSON blocks found in the answer (without the tags). */
    fun toolCallBlocks(): List<String> = toolCallBlocks.toList()

    fun reasoningText(): String {
        val raw = if (nativeReasoning.isNotEmpty()) nativeReasoning.toString() else inlineReasoning.toString()
        return if (raw.contains(" thinking", ignoreCase = true) || raw.contains("</think>", ignoreCase = true)) {
            THINK_TAG_REGEX.replace(raw, "")
        } else {
            raw
        }
    }

    fun answerText(): String = answer.toString().trimStart('\n', '\r', ' ', '\t')

    private fun drain() {
        while (true) {
            when {
                inThink -> {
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

                inToolCall -> {
                    val close = indexOfToken(tail, TOOL_CLOSE)
                    if (close >= 0) {
                        toolCallBuffer.append(tail, 0, close)
                        tail.delete(0, close + TOOL_CLOSE.length)
                        toolCallBlocks.add(toolCallBuffer.toString())
                        toolCallBuffer.clear()
                        inToolCall = false
                    } else {
                        emitTail(toolCallBuffer, holdBack(tail, TOOL_CLOSE))
                        return
                    }
                }

                else -> {
                    val candidates = listOf(
                        OPEN to indexOfToken(tail, OPEN),
                        TOOL_OPEN to indexOfToken(tail, TOOL_OPEN),
                        CLOSE to indexOfToken(tail, CLOSE),
                        TOOL_CLOSE to indexOfToken(tail, TOOL_CLOSE),
                    ).filter { it.second >= 0 }
                    if (candidates.isEmpty()) {
                        emitTail(answer, holdBack(tail, OPEN, CLOSE, TOOL_OPEN, TOOL_CLOSE))
                        return
                    }
                    val (token, index) = candidates.minBy { it.second }
                    answer.append(tail, 0, index)
                    tail.delete(0, index + token.length)
                    when (token) {
                        OPEN -> inThink = true
                        TOOL_OPEN -> inToolCall = true
                        // Stray closing tags are dropped.
                    }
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
        private const val OPEN = " thinking"
        private const val CLOSE = "</think>"
        private const val TOOL_OPEN = "<tool_call>"
        private const val TOOL_CLOSE = "</tool_call>"
        private val THINK_TAG_REGEX = Regex("(?i)</?think>")

        fun splitStored(content: String, nativeReasoning: String?): Pair<String, String> {
            val parser = ThinkingParser()
            if (!nativeReasoning.isNullOrBlank()) parser.addReasoningDelta(nativeReasoning)
            parser.addContentDelta(content)
            parser.finish()
            return parser.reasoningText() to parser.answerText()
        }
    }
}
