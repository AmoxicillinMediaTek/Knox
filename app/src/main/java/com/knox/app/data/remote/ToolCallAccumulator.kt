package com.knox.app.data.remote

import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * One tool-call entry from a single SSE chunk, already normalised by [ChatApi].
 * `arguments` is the raw text of a fragment (delta) or a whole value (message or
 * object/array), never the string "null".
 */
data class ToolCallDelta(
    val index: Int? = null,
    val id: String? = null,
    val name: String? = null,
    val arguments: String? = null,
    /** True when [arguments] is a complete value rather than a streamed fragment. */
    val argumentsComplete: Boolean = false,
)

enum class ToolArgsState { VALID, EMPTY, INVALID, CUT_OFF }

/**
 * Pure accumulator for streamed tool calls. No Android or UI dependencies.
 *
 * Every chunk is folded into exactly one call. A stable id is chosen once, when
 * the call is first seen (provider id when present, otherwise generated), and is
 * reused for the UI row, the database row, the assistant history and the tool
 * result.
 */
class ToolCallAccumulator {

    class Call internal constructor(
        val stableId: String,
        var providerId: String?,
        var index: Int?,
        val order: Int,
    ) {
        var name: String = ""
        private val args = StringBuilder()

        val rawArguments: String get() = args.toString()
        val argLength: Int get() = args.length

        internal fun preview(limit: Int): String =
            if (args.length <= limit) args.toString() else args.substring(0, limit)

        internal fun appendArguments(fragment: String) {
            args.append(fragment)
        }

        internal fun replaceArguments(value: String) {
            args.clear()
            args.append(value)
        }
    }

    data class FinalizedCall(
        val stableId: String,
        val providerId: String?,
        val index: Int?,
        val name: String,
        val rawArguments: String,
    ) {
        fun argsState(cutOff: Boolean): ToolArgsState {
            if (cutOff) return ToolArgsState.CUT_OFF
            val raw = rawArguments.trim()
            if (raw.isEmpty()) return ToolArgsState.EMPTY
            val element = runCatching {
                KnoxJson.parseToJsonElement(ToolCallAccumulator.stripJsonFences(raw))
            }.getOrNull()
            return if (element is JsonObject) ToolArgsState.VALID else ToolArgsState.INVALID
        }
    }

    private val calls = mutableListOf<Call>()
    private var lastTouched: Call? = null

    /** Calls dropped at finalize because they had no name (for logging). */
    val droppedWithoutName: MutableList<String> = mutableListOf()

    fun accept(delta: ToolCallDelta) {
        val index = delta.index
        val id = delta.id?.takeIf { it.isNotBlank() }
        val name = delta.name?.takeIf { it.isNotBlank() }

        val byId = id?.let { wanted -> calls.firstOrNull { it.providerId == wanted } }
        val byIndex = index?.let { wanted -> calls.lastOrNull { it.index == wanted } }

        val target: Call = when {
            byId != null -> byId
            byIndex != null -> {
                if (shouldSplit(byIndex, id, name)) newCall(index, id) else byIndex
            }
            index != null -> newCall(index, id)
            id != null -> newCall(null, id)
            else -> {
                val last = lastTouched
                when {
                    last != null -> last
                    name != null -> newCall(null, null)
                    else -> return
                }
            }
        }

        if (target.providerId == null && id != null) target.providerId = id
        if (name != null) target.name = name
        delta.arguments?.let { value ->
            if (delta.argumentsComplete) target.replaceArguments(value) else target.appendArguments(value)
        }
        lastTouched = target
    }

    /** Lightweight snapshot of in-progress calls for live UI indicators. */
    fun previewCalls(): List<PreviewCall> = calls.map { call ->
        val limit = when (call.name) {
            "write", "edit" -> 8_000
            "present_files" -> 8_000
            else -> 512
        }
        PreviewCall(
            stableId = call.stableId,
            name = call.name,
            rawArguments = call.preview(limit),
            argChars = call.argLength,
        )
    }

    data class PreviewCall(
        val stableId: String,
        val name: String,
        val rawArguments: String,
        /** Full argument length, even when [rawArguments] is a short preview. */
        val argChars: Int,
    )

    fun finalize(): List<FinalizedCall> {
        droppedWithoutName.clear()
        val result = mutableListOf<FinalizedCall>()
        for (call in calls) {
            if (call.name.isBlank()) {
                droppedWithoutName.add("id=${call.stableId} index=${call.index} args=${call.rawArguments.take(200)}")
            } else {
                result.add(
                    FinalizedCall(
                        stableId = call.stableId,
                        providerId = call.providerId,
                        index = call.index,
                        name = call.name,
                        rawArguments = call.rawArguments,
                    ),
                )
            }
        }
        return result
    }

    private fun shouldSplit(existing: Call, id: String?, name: String?): Boolean {
        if (id == null) return false
        if (id == existing.providerId) return false
        if (name == null) return false
        if (existing.name.isBlank()) return false
        return isCompleteJsonObject(existing.rawArguments)
    }

    private fun newCall(index: Int?, providerId: String?): Call {
        val call = Call(
            stableId = providerId ?: generateCallId(),
            providerId = providerId,
            index = index,
            order = calls.size,
        )
        calls.add(call)
        return call
    }

    companion object {
        fun generateCallId(): String =
            "call_" + UUID.randomUUID().toString().replace("-", "").take(24)

        fun isCompleteJsonObject(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            val element = runCatching {
                KnoxJson.parseToJsonElement(stripJsonFences(trimmed))
            }.getOrNull() ?: return false
            return element is JsonObject
        }

        fun stripJsonFences(text: String): String {
            var value = text.trim()
            if (value.startsWith("```")) {
                value = value.removePrefix("```")
                while (value.isNotEmpty() && value.first().isLetter()) value = value.drop(1)
                value = value.trimStart()
                if (value.endsWith("```")) value = value.dropLast(3)
            }
            return value.trim()
        }

        /** Serialises a JSON value compactly; null-aware (JSON null means absent). */
        fun argumentsFrom(element: JsonElement?): Pair<String?, Boolean> {
            if (element == null || element is JsonNull) return null to false
            return when (element) {
                is JsonPrimitive -> element.content to false
                is JsonObject, is JsonArray -> element.toString() to true
                else -> null to false
            }
        }
    }
}
