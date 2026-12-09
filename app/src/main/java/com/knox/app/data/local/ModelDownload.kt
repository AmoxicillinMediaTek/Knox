package com.knox.app.data.local

import com.knox.app.data.db.LocalModelEntity
import kotlinx.serialization.Serializable
import okhttp3.Response
import java.util.Locale

/**
 * The name shown on a card. Older rows built their default name with the
 * underscores replaced by spaces; this recovers the original file stem so
 * existing rows fix themselves without a migration. A user rename is kept.
 */
fun LocalModelEntity.cardTitle(): String {
    if (generalName.isNotBlank()) return displayName
    val stem = fileName.removeSuffix(".gguf")
    return if (displayName == stem.replace('_', ' ')) stem else displayName
}


/** One hop of a model request, with the headers that matter for diagnostics. */
data class RemoteHop(
    /** Host and path only: CDN links are signed, so the query must never be stored. */
    val url: String,
    val status: Int,
    val headers: Map<String, String>,
)

/** What a pre-flight learned about the remote file. */
data class DownloadPlan(
    val fileName: String,
    val size: Long?,
    /** SHA-256 of the whole file, only when the provider gave a valid one. */
    val sha256: String?,
    /** The final response's ETag, used for `If-Range` on a later resume. */
    val etag: String?,
    val hops: List<RemoteHop>,
)

/** Sidecar next to a partial download; lets a resume use the same validator. */
@Serializable
data class PartMeta(
    val url: String,
    val etag: String? = null,
    val total: Long = 0L,
)

/** Headers recorded in the download report, per hop. */
val REPORTED_HEADERS = listOf(
    "Content-Length",
    "Content-Range",
    "Content-Encoding",
    "Content-Type",
    "ETag",
    "X-Linked-Etag",
    "X-Linked-Size",
    "Accept-Ranges",
    "Server",
)

/** The redirect chain, oldest first, each reduced to what the report shows. */
fun Response.reportHops(): List<RemoteHop> {
    val chain = mutableListOf<Response>()
    var cursor: Response? = this
    while (cursor != null) {
        chain.add(cursor)
        cursor = cursor.priorResponse
    }
    return chain.asReversed().map { response ->
        RemoteHop(
            url = "${response.request.url.host}${response.request.url.encodedPath}",
            status = response.code,
            headers = REPORTED_HEADERS.mapNotNull { name ->
                response.header(name)?.let { name to it }
            }.toMap(),
        )
    }
}

/**
 * A single, usable SHA-256 from an ETag-like value: strips a weak marker and
 * quotes and lowercases. 40-character git SHA-1 values and anything else fall
 * through as null, so they are never compared against a SHA-256.
 */
fun normalizeSha256(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    var value = raw.trim()
    if (value.startsWith("W/", ignoreCase = true)) value = value.substring(2)
    value = value.trim().trim('"').trim().lowercase(Locale.US)
    return value.takeIf { SHA256_PATTERN.matches(it) }
}

private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
