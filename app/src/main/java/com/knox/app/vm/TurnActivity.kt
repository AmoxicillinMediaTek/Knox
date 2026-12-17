package com.knox.app.vm

import androidx.compose.runtime.Immutable
import com.knox.app.data.export.KnoxJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The single live phase of an active turn. It is UI-only state owned by the
 * ViewModel and never written to Room; after Stop the affected rows are marked
 * cancelled and this returns to [Idle].
 */
sealed interface TurnActivity {
    data object Idle : TurnActivity
    data class Connecting(val label: String = "Loading...") : TurnActivity
    data class PreparingTool(val callId: String, val name: String) : TurnActivity
    data class RunningTool(val callId: String, val name: String, val startedAt: Long) : TurnActivity
}

/**
 * An in-memory tool call shown while the model is still streaming its
 * arguments, or during the brief hand-off to the stored running row. It holds
 * only a short preview and character count, never a full write payload.
 */
@Immutable
data class LiveToolUi(
    val callId: String,
    val name: String,
    /** preparing, running or cancelled. */
    val status: String,
    val path: String? = null,
    val argChars: Int = 0,
    val preview: String = "",
    val startedAt: Long = 0L,
    val skeletonPaths: List<String> = emptyList(),
) {
    val preparing: Boolean get() = status == "preparing"
    val running: Boolean get() = status == "running"
    val cancelled: Boolean get() = status == "cancelled"
    val displayName: String get() = name.ifBlank { "tool" }
}

/** Best-effort string field extraction from partial JSON arguments. */
private fun partialJsonString(raw: String, keys: List<String>): String? {
    val sample = raw.take(8_000)
    for (key in keys) {
        val match = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"?")
            .find(sample) ?: continue
        val value = unescapeJsonString(match.groupValues[1])
        if (value.isNotBlank()) return value
    }
    return null
}

/** Best-effort `path` extraction from partial read/write/edit arguments. */
fun partialToolPath(raw: String): String? =
    partialJsonString(raw, listOf("path"))?.trim()?.take(300)

/** Partial bash command (or cmd alias), flattened and capped for a live preview. */
fun partialToolCommand(raw: String): String =
    partialJsonString(raw, listOf("command", "cmd"))
        .orEmpty()
        .replace('\n', ' ')
        .trim()
        .take(300)

/** Partial web_search query. */
fun partialSearchQuery(raw: String): String =
    partialJsonString(raw, listOf("query", "q", "search_query"))
        .orEmpty()
        .replace('\n', ' ')
        .trim()
        .take(300)

/** Partial web_fetch URL. */
fun partialFetchUrl(raw: String): String =
    partialJsonString(raw, listOf("url", "uri", "link", "target_url"))
        .orEmpty()
        .trim()
        .take(300)

/** Host part of a URL, tolerating partial URLs while arguments still stream. */
fun liveHost(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    val scheme = trimmed.indexOf("://")
    val rest = if (scheme >= 0) trimmed.substring(scheme + 3) else trimmed
    val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val authority = if (end >= 0) rest.substring(0, end) else rest
    return authority.substringAfterLast('@').substringBefore(':').take(120)
}

/** Paths known so far from a partial or final `present_files` argument. */
fun partialPresentPaths(raw: String): List<String> {
    val strict = runCatching {
        KnoxJson.parseToJsonElement(raw) as? JsonObject
    }.getOrNull()
    val strictPaths = (strict?.get("paths") as? JsonArray)
        ?.mapNotNull { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        ?.filter { it.isNotBlank() }
        ?.take(12)
    if (!strictPaths.isNullOrEmpty()) return strictPaths

    val key = raw.indexOf("\"paths\"")
    if (key < 0) return emptyList()
    val open = raw.indexOf('[', key)
    if (open < 0) return emptyList()
    val tail = raw.substring(open + 1)
    return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        .findAll(tail)
        .mapNotNull { unescapeJsonString(it.groupValues[1]).takeIf { path -> path.isNotBlank() } }
        .take(12)
        .toList()
}

private fun unescapeJsonString(value: String): String =
    value.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n").replace("\\t", "\t")
