package com.knox.app.data.remote

import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-memory log of the whole last turn (all rounds). It never contains the
 * Authorization header or the API key and is never written to disk.
 */
object RequestLog {

    private const val MAX_TOTAL = 200_000
    /** The rounds that keep their full details. */
    private const val MAX_DETAILED_ROUNDS = 5
    /** The rounds that keep their one-line summary. */
    private const val MAX_ROUND_SUMMARIES = 500
    private const val MAX_INTERESTING_LINES = 200
    private const val MAX_LAST_LINES = 30
    private const val MAX_LINE = 1_000
    private const val MAX_MESSAGE = 300
    private const val MAX_TOOL_TEXT = 2_000

    enum class TurnState { IDLE, STREAMING, FINISHED, FAILED, STOPPED }

    data class CallSnapshot(
        val stableId: String,
        val providerId: String?,
        val index: Int?,
        val name: String,
        val arguments: String,
        val state: ToolArgsState,
    )

    /** Extra request options that are not visible in the JSON body. */
    data class RequestMeta(
        val effort: String = "default",
        val sendThinking: String = "auto",
        val local: Boolean = false,
        val localEngine: String? = null,
        val toolsNote: String? = null,
        val toolsEnabled: Boolean? = null,
    )

    private class Round(val number: Int) {
        var compaction = false
        /** The one-line summary that is kept when the details are dropped. */
        var summary: String = ""
        /** True when the details of this round were dropped to save memory. */
        var trimmed = false
        var url: String? = null
        var model: String? = null
        var params: String = ""
        var effort: String = "default"
        var sendThinking: String = "auto"
        var localEngine: String? = null
        var toolsNote: String? = null
        var toolsEnabled: Boolean? = null
        val addedMessages = StringBuilder()
        var httpStatus: Int? = null
        var attempts = 0
        val interesting = ArrayDeque<String>()
        val lastLines = ArrayDeque<String>()
        val finishReasons = mutableListOf<String>()
        val calls = mutableListOf<CallSnapshot>()
        var retryTools = false
        var retryReasoning = false
        var retryParallel = false
        var retryThinking = false
        var retryStreamOptions = false
        var usage: Usage? = null
    }

    private val lock = Any()
    private val rounds = mutableListOf<Round>()
    private var current: Round? = null
    private var state = TurnState.IDLE
    private var loggedMessageCount = 0
    private var startedAt = 0L
    private var nextIsCompaction = false
    private var stoppedByUserRound: Int? = null
    private var droppedRounds = 0
    private var skillsEnabled = 0
    private var skillsCoreLoaded = false
    private var skillGateBlocks = 0

    fun beginTurn(compaction: Boolean = false) = synchronized(lock) {
        rounds.clear()
        current = null
        state = TurnState.STREAMING
        loggedMessageCount = 0
        startedAt = System.currentTimeMillis()
        nextIsCompaction = compaction
        stoppedByUserRound = null
        droppedRounds = 0
        skillsEnabled = 0
        skillsCoreLoaded = false
        skillGateBlocks = 0
    }

    fun beginRound(number: Int) = synchronized(lock) {
        if (state == TurnState.IDLE) {
            rounds.clear()
            loggedMessageCount = 0
            startedAt = System.currentTimeMillis()
            state = TurnState.STREAMING
        }
        val round = Round(number).also {
            it.compaction = nextIsCompaction
            nextIsCompaction = false
        }
        rounds.add(round)
        current = round
        state = TurnState.STREAMING
        trimRounds()
    }

    /**
     * Keeps the memory of the log small when a turn has many rounds: the
     * details of the oldest rounds are dropped and only their one-line
     * summary is kept. The summaries themselves are capped.
     */
    private fun trimRounds() {
        while (rounds.size > MAX_ROUND_SUMMARIES) {
            val oldest = rounds.removeAt(0)
            droppedRounds++
            if (oldest.summary.isBlank()) oldest.summary = oldest.oneLineSummary()
        }
        val keepFrom = (rounds.size - MAX_DETAILED_ROUNDS).coerceAtLeast(0)
        for (index in 0 until keepFrom) {
            val round = rounds[index]
            if (round.trimmed) continue
            round.trimmed = true
            if (round.summary.isBlank()) round.summary = round.oneLineSummary()
            round.addedMessages.setLength(0)
            round.interesting.clear()
            round.lastLines.clear()
            round.calls.clear()
        }
    }

    /** The one-line summary of a round. */
    private fun Round.oneLineSummary(): String {
        val calls = calls.joinToString(", ") { "${it.name}(${it.arguments.length})" }
        val text = calls.ifBlank { "(no tool calls)" }
        return "  ${number}: ${model ?: "(unknown)"} $text"
    }

    fun beginRequest(url: String, requestJson: String, meta: RequestMeta = RequestMeta()) = synchronized(lock) {
        if (state == TurnState.IDLE) {
            startedAt = System.currentTimeMillis()
            state = TurnState.STREAMING
        }
        val round = current ?: Round(rounds.size + 1).also {
            it.compaction = nextIsCompaction
            nextIsCompaction = false
            rounds.add(it)
            current = it
        }
        round.attempts++
        round.url = url.substringBefore('?')
        round.effort = meta.effort
        round.sendThinking = meta.sendThinking
        round.localEngine = meta.localEngine ?: round.localEngine
        round.toolsNote = meta.toolsNote ?: round.toolsNote
        round.toolsEnabled = meta.toolsEnabled ?: round.toolsEnabled
        val root = runCatching { KnoxJson.parseToJsonElement(requestJson) as? JsonObject }.getOrNull()
        round.model = root?.get("model").asStringOrNull()
        round.params = describeParams(root, meta)
        val messages = root?.get("messages") as? JsonArray
        if (messages != null) {
            val start = loggedMessageCount.coerceAtMost(messages.size)
            for (index in start until messages.size) {
                round.addedMessages.appendLine(formatMessage(messages[index]))
            }
            loggedMessageCount = messages.size
        }
        if (round.attempts == 1) {
            round.httpStatus = null
            round.interesting.clear()
            round.lastLines.clear()
        }
    }

    fun setStatus(code: Int) = synchronized(lock) { current?.httpStatus = code }

    fun recordLine(line: String) {
        synchronized(lock) {
            val round = current ?: return
            val cut = if (line.length > MAX_LINE) line.substring(0, MAX_LINE) else line
            round.lastLines.addLast(cut)
            while (round.lastLines.size > MAX_LAST_LINES) round.lastLines.removeFirst()
            val finishReason = containsIgnoreCase(line, "\"finish_reason\"") &&
                !containsIgnoreCase(line, "\"finish_reason\":null") &&
                !containsIgnoreCase(line, "\"finish_reason\": null")
            if (containsIgnoreCase(line, "\"tool_calls\"") ||
                containsIgnoreCase(line, "\"function_call\"") ||
                finishReason
            ) {
                round.interesting.addLast(cut)
                while (round.interesting.size > MAX_INTERESTING_LINES) round.interesting.removeFirst()
            }
        }
    }

    private fun containsIgnoreCase(text: String, needle: String): Boolean {
        if (needle.isEmpty()) return true
        val max = text.length - needle.length
        var i = 0
        while (i <= max) {
            if (text.regionMatches(i, needle, 0, needle.length, ignoreCase = true)) return true
            i++
        }
        return false
    }

    fun noteFinishReason(reason: String) {
        synchronized(lock) {
            val round = current ?: return
            if (reason.isNotBlank() && reason !in round.finishReasons) round.finishReasons.add(reason)
        }
    }

    fun noteToolsRetry() = synchronized(lock) { current?.retryTools = true }

    fun noteReasoningRetry() = synchronized(lock) { current?.retryReasoning = true }

    fun noteParallelRetry() = synchronized(lock) { current?.retryParallel = true }

    fun noteThinkingRetry() = synchronized(lock) { current?.retryThinking = true }

    fun noteStreamOptionsRetry() = synchronized(lock) { current?.retryStreamOptions = true }

    /** The user pressed Stop during the given round. */
    fun noteStoppedByUser(round: Int) = synchronized(lock) { stoppedByUserRound = round }

    /** The skills of this turn: how many are enabled, whether the core skill was loaded. */
    fun noteSkills(enabled: Int, coreLoaded: Boolean, gateBlocks: Int) = synchronized(lock) {
        skillsEnabled = enabled
        skillsCoreLoaded = coreLoaded
        skillGateBlocks = gateBlocks
    }

    fun noteUsage(usage: Usage) = synchronized(lock) { current?.usage = usage }

    fun setParsedCalls(calls: List<CallSnapshot>) = synchronized(lock) {
        current?.calls?.clear()
        current?.calls?.addAll(calls)
    }

    fun finishTurn(result: TurnState) = synchronized(lock) {
        state = result
        current = null
    }

    fun isEmpty(): Boolean = synchronized(lock) { rounds.isEmpty() }

    fun summary(): String {
        return synchronized(lock) {
            if (rounds.isEmpty()) return ""
            val builder = StringBuilder()
            builder.appendLine("Last turn request log")
            builder.appendLine("Kind: ${if (rounds.any { it.compaction }) "context compaction" else "chat"}")
            builder.appendLine("State: ${state.label()}")
            stoppedByUserRound?.let { builder.appendLine("Stopped by user in round $it") }
            builder.appendLine("Rounds: ${rounds.size + droppedRounds}")
            if (droppedRounds > 0) {
                builder.appendLine("  ($droppedRounds earlier rounds are only summarized)")
            }
            builder.appendLine("Tool calls per round:")
            rounds.forEach { round ->
                val calls = round.calls
                val text = if (calls.isEmpty()) {
                    "(none)"
                } else {
                    calls.joinToString(", ") { "${it.name}(args ${it.arguments.length})" }
                }
                builder.appendLine("  ${round.number}: $text")
            }
            val reasons = rounds.flatMap { it.finishReasons }.distinct()
            builder.appendLine("finish_reason seen: ${reasons.joinToString(", ").ifBlank { "(none)" }}")
            builder.appendLine(
                "Retries: tools=${yesNo(rounds.any { it.retryTools })}, " +
                    "reasoning_effort=${yesNo(rounds.any { it.retryReasoning })}, " +
                    "parallel_tool_calls=${yesNo(rounds.any { it.retryParallel })}, " +
                    "reasoning_content=${yesNo(rounds.any { it.retryThinking })}, " +
                    "stream_options=${yesNo(rounds.any { it.retryStreamOptions })}",
            )
            val toolsNote = rounds.mapNotNull { round ->
                round.toolsEnabled?.let { enabled ->
                    (if (enabled) "enabled" else "disabled") +
                        round.toolsNote?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                }
            }.distinct().joinToString("; ")
            if (toolsNote.isNotBlank()) builder.appendLine("Tools: $toolsNote")
            builder.appendLine(
                "skills enabled: ${skillsEnabled}, core loaded: ${yesNo(skillsCoreLoaded)}, " +
                    "gate blocks: $skillGateBlocks",
            )
            val localEngine = rounds.mapNotNull { it.localEngine }.distinct().joinToString(", ")
            if (localEngine.isNotBlank()) builder.appendLine("Local engine: llama.cpp $localEngine")
            val usage = rounds.lastOrNull { it.usage != null }?.usage
            builder.appendLine(
                "Usage: prompt=${usage?.promptTokens ?: "(none)"}, " +
                    "completion=${usage?.completionTokens ?: "(none)"}, " +
                    "total=${usage?.totalTokens ?: "(none)"}",
            )
            builder.appendLine(
                "Started: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(startedAt))}",
            )
            return builder.toString()
        }
    }

    fun details(): String {
        return synchronized(lock) {
            if (rounds.isEmpty()) return ""
            val builder = StringBuilder()
            for (round in rounds) {
                builder.appendLine()
                builder.appendLine("=== Round ${round.number} ===" + if (round.compaction) " (context compaction)" else "")
                if (round.trimmed) {
                    builder.appendLine(round.summary.ifBlank { "  (the details of this round were dropped)" })
                    continue
                }
                builder.appendLine("Request: ${round.url ?: "(none)"}")
                builder.appendLine("Model: ${round.model ?: "(unknown)"}")
                builder.appendLine("Attempts: ${round.attempts}")
                builder.appendLine("Params: ${round.params}")
                builder.appendLine("Reasoning: effort=${round.effort}, send_thinking=${round.sendThinking}")
                if (round.localEngine != null) builder.appendLine("Local engine: llama.cpp ${round.localEngine}")
                if (round.toolsNote != null || round.toolsEnabled != null) {
                    val status = round.toolsEnabled?.let { if (it) "enabled" else "disabled" }
                        ?: if (round.params.contains("tools=enabled")) "enabled" else "disabled"
                    builder.appendLine(
                        "Tools: $status" +
                            round.toolsNote?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty(),
                    )
                }
                builder.appendLine("Messages added since previous round:")
                if (round.addedMessages.isEmpty()) {
                    builder.appendLine("  (none)")
                } else {
                    builder.append(round.addedMessages)
                }
                builder.appendLine("Response: HTTP ${round.httpStatus ?: "(none)"}")
                builder.appendLine(
                    "Usage: prompt=${round.usage?.promptTokens ?: "(none)"} " +
                        "completion=${round.usage?.completionTokens ?: "(none)"} " +
                        "total=${round.usage?.totalTokens ?: "(none)"}",
                )
                builder.appendLine("SSE lines with tool_calls/function_call/finish_reason (${round.interesting.size}):")
                if (round.interesting.isEmpty()) {
                    builder.appendLine("  (none)")
                } else {
                    round.interesting.forEach { builder.appendLine(it) }
                }
                builder.appendLine("Last ${round.lastLines.size} raw SSE lines:")
                if (round.lastLines.isEmpty()) {
                    builder.appendLine("  (none)")
                } else {
                    round.lastLines.forEach { builder.appendLine(it) }
                }
                builder.appendLine("Parsed tool calls:")
                if (round.calls.isEmpty()) {
                    builder.appendLine("  (none)")
                } else {
                    round.calls.forEach { call ->
                        builder.appendLine(
                            "  id=${call.stableId} provider_id=${call.providerId ?: "(none)"} " +
                                "index=${call.index ?: "(none)"} name=${call.name} " +
                                "args_len=${call.arguments.length} state=${call.state.name.lowercase()}",
                        )
                        builder.appendLine("    args=${call.arguments.take(MAX_TOOL_TEXT)}")
                    }
                }
            }
            return builder.toString().take(MAX_TOTAL)
        }
    }

    fun snapshot(): String {
        return synchronized(lock) {
            if (rounds.isEmpty()) return ""
            val builder = StringBuilder()
            builder.append(summary())
            builder.append(details())
            return builder.toString().take(MAX_TOTAL)
        }
    }

    private fun describeParams(root: JsonObject?, meta: RequestMeta): String {
        if (root == null) return "(unreadable)"
        val parts = mutableListOf<String>()
        parts.add("stream=${root["stream"].asStringOrNull() ?: "?"}")
        parts.add("temperature=${root["temperature"].asStringOrNull() ?: "omitted"}")
        parts.add("max_tokens=${root["max_tokens"].asStringOrNull() ?: "omitted"}")
        parts.add("reasoning_effort=${root["reasoning_effort"].asStringOrNull() ?: "omitted"}")
        parts.add("effort=${meta.effort}")
        parts.add("send_thinking=${meta.sendThinking}")
        val toolsEnabled = meta.toolsEnabled ?: (root["tools"] is JsonArray)
        parts.add(
            "tools=" + (if (toolsEnabled) "enabled" else "disabled") +
                (meta.toolsNote?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
        )
        parts.add("tool_choice=${root["tool_choice"].asStringOrNull() ?: "omitted"}")
        parts.add("parallel_tool_calls=${root["parallel_tool_calls"].asStringOrNull() ?: "omitted"}")
        parts.add("stream_options=${if (root["stream_options"] is JsonObject) "yes" else "omitted"}")
        return parts.joinToString(", ")
    }

    private fun formatMessage(element: JsonElement): String {
        val obj = element as? JsonObject ?: return "  ? ${element.toString().take(MAX_MESSAGE)}"
        val role = obj["role"].asStringOrNull() ?: "?"
        val builder = StringBuilder("  [$role]")
        val content = obj["content"].asStringOrNull()
        if (!content.isNullOrBlank()) {
            val limit = if (role == "tool") MAX_TOOL_TEXT else MAX_MESSAGE
            builder.append(' ').append(content.take(limit))
        }
        obj["tool_call_id"].asStringOrNull()?.let { builder.append(" tool_call_id=").append(it) }
        (obj["tool_calls"] as? JsonArray)?.forEach { call ->
            val callObject = call as? JsonObject ?: return@forEach
            val function = callObject["function"] as? JsonObject
            builder.appendLine()
            builder.append("    tool_call id=").append(callObject["id"].asStringOrNull() ?: "?")
            builder.append(" name=").append(function?.get("name").asStringOrNull() ?: "?")
            val arguments = function?.get("arguments").asStringOrNull() ?: ""
            builder.append(" arguments=").append(arguments.take(MAX_TOOL_TEXT))
        }
        return builder.toString()
    }

    private fun JsonElement?.asStringOrNull(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

    private fun TurnState.label(): String = when (this) {
        TurnState.IDLE -> "idle"
        TurnState.STREAMING -> "streaming"
        TurnState.FINISHED -> "finished"
        TurnState.FAILED -> "failed"
        TurnState.STOPPED -> "stopped"
    }
}
