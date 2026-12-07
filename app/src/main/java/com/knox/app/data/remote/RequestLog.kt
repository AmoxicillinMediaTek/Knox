package com.knox.app.data.remote

import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-memory log of the last request only. Never includes the Authorization
 * header or API key, and never touches disk.
 */
object RequestLog {

    private const val MAX_LINES = 300
    private const val MAX_LINE_LENGTH = 500
    private const val MAX_TOTAL = 100_000

    private val lock = Any()
    private var url: String? = null
    private var body: String? = null
    private val lines = ArrayDeque<String>()
    private var status: Int? = null
    private var rounds = 0
    private val callsPerRound = mutableListOf<List<String>>()
    private val finishReasons = mutableListOf<String>()
    private var toolsRetry = false
    private var reasoningRetry = false
    private var timestamp = 0L

    fun isEmpty(): Boolean = synchronized(lock) { url == null }

    fun start(requestUrl: String, requestBody: String) {
        synchronized(lock) {
            url = requestUrl.substringBefore('?')
            body = trimBody(requestBody)
            lines.clear()
            status = null
            rounds = 0
            callsPerRound.clear()
            finishReasons.clear()
            toolsRetry = false
            reasoningRetry = false
            timestamp = System.currentTimeMillis()
        }
    }

    fun setStatus(code: Int) {
        synchronized(lock) { status = code }
    }

    fun recordLine(line: String) {
        synchronized(lock) {
            lines.addLast(line.take(MAX_LINE_LENGTH))
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    fun recordRound(toolNames: List<String>, finishReason: String?) {
        synchronized(lock) {
            rounds++
            callsPerRound.add(toolNames)
            if (!finishReason.isNullOrBlank() && !finishReasons.contains(finishReason)) {
                finishReasons.add(finishReason)
            }
        }
    }

    fun noteToolsRetry() = synchronized(lock) { toolsRetry = true }

    fun noteReasoningRetry() = synchronized(lock) { reasoningRetry = true }

    fun snapshot(): String = synchronized(lock) {
        if (url == null) return ""
        val builder = StringBuilder()
        builder.appendLine("HTTP status: ${status ?: "?"}")
        builder.appendLine("Rounds: $rounds")
        builder.appendLine("Tool calls per round:")
        callsPerRound.forEachIndexed { index, names ->
            builder.appendLine("  ${index + 1}: ${if (names.isEmpty()) "(none)" else names.joinToString(", ")}")
        }
        builder.appendLine("finish_reason seen: ${finishReasons.joinToString(", ").ifBlank { "(none)" }}")
        builder.appendLine("Retry without tools: ${if (toolsRetry) "yes" else "no"}")
        builder.appendLine("Retry without reasoning_effort: ${if (reasoningRetry) "yes" else "no"}")
        builder.appendLine(
            "Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestamp))}",
        )
        builder.appendLine()
        builder.appendLine("URL: $url")
        builder.appendLine("Request body (message content trimmed to 200 chars):")
        builder.appendLine(body.orEmpty())
        builder.appendLine()
        builder.appendLine("Last ${lines.size} SSE lines (cut to 500 chars):")
        lines.forEach { builder.appendLine(it) }
        builder.toString().take(MAX_TOTAL)
    }

    private fun trimBody(json: String): String {
        return try {
            val root = KnoxJson.parseToJsonElement(json) as? JsonObject ?: return json.take(MAX_TOTAL)
            val copy = root.toMutableMap()
            val messages = copy["messages"] as? JsonArray
            if (messages != null) {
                val trimmed = buildJsonArray {
                    messages.forEach { element ->
                        val obj = element as? JsonObject
                        if (obj == null) {
                            add(element)
                        } else {
                            val map = obj.toMutableMap()
                            val content = map["content"]
                            if (content is JsonPrimitive && content.isString) {
                                map["content"] = JsonPrimitive(content.content.take(200))
                            }
                            add(JsonObject(map))
                        }
                    }
                }
                copy["messages"] = trimmed
            }
            JsonObject(copy).toString().take(MAX_TOTAL)
        } catch (t: Throwable) {
            json.take(MAX_TOTAL)
        }
    }
}
