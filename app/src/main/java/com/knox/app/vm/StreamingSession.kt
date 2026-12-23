package com.knox.app.vm

import androidx.compose.runtime.Immutable
import com.knox.app.util.ThinkingParser

/**
 * Immutable text snapshot of the active streaming message. Published at most
 * once every 80 ms and only when the streamed text version changed.
 */
@Immutable
data class StreamingSnapshot(
    val messageId: Long? = null,
    val reasoning: String = "",
    val answer: String = "",
    val version: Long = 0L,
)

/** A partial Room update payload; only changed columns are written. */
data class StreamingPersist(
    val content: String,
    val contentChanged: Boolean,
    val reasoning: String?,
    val reasoningChanged: Boolean,
    val thinkingMs: Long?,
    val thinkingChanged: Boolean,
    /** Buffer version this payload was taken from; an older one never wins. */
    val version: Long = 0L,
)

/** Final text captured from the streaming buffer before the row is saved. */
data class StreamingFinal(
    val content: String,
    val reasoning: String?,
    val thinkingMs: Long?,
)

/**
 * Per-round buffered streaming output. All parser work happens on the caller's
 * IO coroutine under one lock; snapshots are copied only by the 80 ms flusher
 * and partial persistence is computed at most once per second.
 */
class StreamingSession(
    val messageId: Long,
    val startedAt: Long,
) {
    private val lock = Any()
    private val parser = ThinkingParser()
    private var version = 0L
    private var answerStarted = false
    private var thinkingMs: Long? = null
    private var hasOutput = false
    private var closed = false
    private var lastContent = ""
    private var lastReasoning: String? = null
    private var lastThinkingMs: Long? = null
    private var lastEventAt = System.currentTimeMillis()

    val answerStartedFlag: Boolean get() = synchronized(lock) { answerStarted }
    val thinkingMsValue: Long? get() = synchronized(lock) { thinkingMs }
    val lastEventAtValue: Long get() = synchronized(lock) { lastEventAt }

    /** Marks any SSE event so the UI can tell a slow pause from a stall. */
    fun touch() {
        synchronized(lock) { lastEventAt = System.currentTimeMillis() }
    }

    /** Returns true when [hasOutput] flipped from false to true. */
    fun addReasoningDelta(text: String): Boolean = synchronized(lock) {
        if (closed || text.isEmpty()) return false
        parser.addReasoningDelta(text)
        lastEventAt = System.currentTimeMillis()
        version++
        val flipped = !hasOutput
        hasOutput = true
        flipped
    }

    /** Returns true when [hasOutput] flipped from false to true. */
    fun addContentDelta(text: String): Boolean = synchronized(lock) {
        if (closed || text.isEmpty()) return false
        parser.addContentDelta(text)
        lastEventAt = System.currentTimeMillis()
        version++
        if (!answerStarted && parser.hasAnswerText) {
            answerStarted = true
            thinkingMs = System.currentTimeMillis() - startedAt
        }
        val flipped = !hasOutput && (parser.hasAnswerText || parser.hadAnyReasoning)
        if (parser.hasAnswerText || parser.hadAnyReasoning) hasOutput = true
        flipped
    }

    /** Returns the first snapshot newer than [publishedVersion], if any. */
    fun snapshotIfNewer(publishedVersion: Long): StreamingSnapshot? = synchronized(lock) {
        if (closed || version == publishedVersion) return null
        StreamingSnapshot(
            messageId = messageId,
            reasoning = parser.reasoningText(),
            answer = parser.answerText(),
            version = version,
        )
    }

    /** Computes changed columns for a periodic Room update; null when unchanged or closed. */
    fun pendingPersist(): StreamingPersist? = synchronized(lock) {
        if (closed) return null
        // Streaming text is prefix-stable: only the start of the whole text
        // is cleaned, never its end while the stream is still growing.
        val content = parser.answerText()
        val reasoning = parser.reasoningText()
            .trimStart('\n', '\r', ' ', '\t')
            .ifBlank { null }
        val thinking = thinkingMs
        val contentChanged = content != lastContent
        val reasoningChanged = reasoning != lastReasoning
        val thinkingChanged = thinking != lastThinkingMs
        if (!contentChanged && !reasoningChanged && !thinkingChanged) return null
        lastContent = content
        lastReasoning = reasoning
        lastThinkingMs = thinking
        StreamingPersist(
            content = content,
            contentChanged = contentChanged,
            reasoning = reasoning,
            reasoningChanged = reasoningChanged,
            thinkingMs = thinking,
            thinkingChanged = thinkingChanged,
            version = version,
        )
    }

    /** Finishes the parser and returns the final trimmed text without closing the session. */
    fun finish(): StreamingFinal = synchronized(lock) {
        parser.finish()
        if (!answerStarted && parser.hasAnswerText) {
            answerStarted = true
            thinkingMs = System.currentTimeMillis() - startedAt
        }
        StreamingFinal(
            content = parser.answerText().trim(),
            reasoning = parser.reasoningText().trim().ifBlank { null },
            thinkingMs = thinkingMs,
        )
    }

    fun toolCallBlocks(): List<String> = synchronized(lock) { parser.toolCallBlocks() }

    fun isClosed(): Boolean = synchronized(lock) { closed }

    fun close() {
        synchronized(lock) { closed = true }
    }
}
