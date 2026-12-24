package com.knox.app.data.context

import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Rough token breakdown shown on the Context page. */
data class ContextBreakdown(
    val systemAndTools: Long = 0L,
    val messages: Long = 0L,
    val toolResults: Long = 0L,
    val summary: Long = 0L,
) {
    val total: Long get() = systemAndTools + messages + toolResults + summary
}

/** Current context-window use for the active model. */
data class ContextUsage(
    val tokens: Long,
    val limit: Long?,
    /** False only when the token count comes from a real provider usage anchor. */
    val estimated: Boolean,
    val breakdown: ContextBreakdown = ContextBreakdown(),
    /** "provider", "manual" or "unknown". */
    val source: String = "unknown",
) {
    val percent: Int? get() = limit?.takeIf { it > 0L }?.let { ((tokens * 100.0) / it).roundToInt() }
    val hasLimit: Boolean get() = limit != null && limit > 0L
}

/**
 * Pure (no Android) token estimation. Estimates match what would be sent:
 * ceil(chars / 4) per text, 800 tokens per image and JSON length / 4 for the
 * tool schemas.
 */
object ContextEstimator {

    const val IMAGE_TOKENS: Long = 800L

    fun estimateText(text: String?): Long {
        if (text.isNullOrEmpty()) return 0L
        return ((text.length + 3) / 4).toLong()
    }

    /** Estimates a full request body (tools plus messages). */
    fun estimateRequestBody(bodyJson: String?): Long {
        if (bodyJson.isNullOrBlank()) return 0L
        val root = runCatching { KnoxJson.parseToJsonElement(bodyJson) as? JsonObject }.getOrNull() ?: return 0L
        val tools = root["tools"] as? JsonArray
        return estimateTools(tools) + estimateMessages(root["messages"] as? JsonArray)
    }

    fun estimateTools(tools: JsonArray?): Long =
        if (tools == null) 0L else estimateText(tools.toString())

    fun estimateMessages(messages: JsonArray?): Long {
        if (messages == null) return 0L
        return messages.sumOf { estimateMessageJson(it) }
    }

    private fun estimateMessageJson(element: JsonElement): Long {
        val obj = element as? JsonObject ?: return estimateText(element.toString())
        var total = 0L
        total += estimateContent(obj["content"])
        total += estimateText(obj["reasoning_content"].stringValue())
        total += estimateText(obj["reasoning"].stringValue())
        val calls = obj["tool_calls"] as? JsonArray
        if (calls != null) {
            calls.forEach { call ->
                val callObj = call as? JsonObject ?: return@forEach
                val function = callObj["function"] as? JsonObject
                total += estimateText(function?.get("name").stringValue())
                total += estimateText(function?.get("arguments").stringValue())
            }
        }
        return total
    }

    private fun estimateContent(element: JsonElement?): Long {
        if (element == null || element is JsonNull) return 0L
        return when (element) {
            is JsonPrimitive -> estimateText(element.content)
            is JsonArray -> element.sumOf { part ->
                val obj = part as? JsonObject ?: return@sumOf estimateText(part.toString())
                when (obj["type"].stringValue()) {
                    "image_url", "image" -> IMAGE_TOKENS
                    else -> estimateText(obj["text"].stringValue())
                }
            }

            is JsonObject -> estimateText(element.toString())
            else -> 0L
        }
    }

    /**
     * Estimates one stored message. Tool-call arguments count as text, and
     * attached images count as 800 tokens each.
     */
    fun estimateStoredMessage(
        role: String,
        content: String,
        reasoning: String?,
        toolCallsJson: String?,
        attachmentsJson: String?,
    ): Long {
        var total = estimateText(content)
        if (role == "assistant") {
            total += estimateText(reasoning)
            total += estimateToolCalls(toolCallsJson)
        }
        total += imageCount(attachmentsJson) * IMAGE_TOKENS
        return total
    }

    private fun estimateToolCalls(json: String?): Long {
        if (json.isNullOrBlank()) return 0L
        val array = runCatching { KnoxJson.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return 0L
        return array.sumOf { call ->
            val obj = call as? JsonObject ?: return@sumOf 0L
            val function = obj["function"] as? JsonObject
            estimateText(function?.get("name").stringValue()) +
                estimateText(function?.get("arguments").stringValue())
        }
    }

    /** The images of a message: they are sent as image parts. */
    private fun imageCount(json: String?): Int {
        if (json.isNullOrBlank()) return 0
        val array = runCatching { KnoxJson.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return 0
        return array.count { element ->
            val obj = element as? JsonObject ?: return@count false
            val kind = obj["kind"].stringValue()
            val type = obj["type"].stringValue()
            kind == "image" || type == "image"
        }
    }

    /** 980 stays "980", 12450 becomes "12.4k", 131072 becomes "131k". */
    fun formatTokens(tokens: Long): String {
        val value = tokens.coerceAtLeast(0L)
        return when {
            value < 1_000L -> value.toString()
            value < 1_000_000L -> {
                val k = value / 1_000.0
                val text = if (k >= 100.0) {
                    k.roundToLong().toString()
                } else {
                    String.format(Locale.US, "%.1f", k).trimEnd('0').trimEnd('.')
                }
                "${text}k"
            }

            else -> {
                val millions = value / 1_000_000.0
                val text = if (millions == millions.roundToLong().toDouble()) {
                    millions.roundToLong().toString()
                } else {
                    String.format(Locale.US, "%.1f", millions).trimEnd('0').trimEnd('.')
                }
                "${text}M"
            }
        }
    }

    private fun JsonElement?.stringValue(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }
}
