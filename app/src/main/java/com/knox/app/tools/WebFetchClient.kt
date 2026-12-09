package com.knox.app.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Buffer
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Fetches one page over HTTPS and returns its readable text. No API key, no
 * Alpine and no JavaScript; private/local addresses are blocked both up front
 * and at DNS resolution time. Reads are capped, redirects are followed
 * manually, and the extracted text is cached so pagination does not download
 * the page again.
 */
class WebFetchClient(baseClient: OkHttpClient) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .dns(GuardedDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private data class CachedPage(
        val finalUrl: String,
        val statusCode: Int,
        val contentType: String,
        val title: String,
        val text: String,
        val note: String?,
        val at: Long,
    )

    private sealed interface PageResult {
        data class Success(val page: CachedPage) : PageResult
        data class Failure(val statusCode: Int?, val message: String) : PageResult
    }

    private enum class ContentKind { HTML, TEXT, BINARY }

    private val cache = LinkedHashMap<String, CachedPage>()

    suspend fun fetch(
        rawUrl: String,
        maxChars: Int,
        startIndex: Int,
        includeLinks: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val requested = rawUrl.trim()
        val normalized = try {
            UrlGuard.normalize(requested)
        } catch (e: BlockedAddressException) {
            return@withContext errorJson(requested, null, BLOCKED_MESSAGE)
        } catch (e: Exception) {
            return@withContext errorJson(requested, null, INVALID_MESSAGE)
        }

        val limit = maxChars.coerceIn(MIN_CHARS, MAX_CHARS)
        val start = startIndex.coerceAtLeast(0)
        val key = normalized + "|" + includeLinks
        val cachedPage = cached(key)

        val page = cachedPage ?: run {
            when (val result = fetchPage(normalized, includeLinks)) {
                is PageResult.Failure -> return@withContext errorJson(requested, result.statusCode, result.message)
                is PageResult.Success -> {
                    store(key, result.page)
                    if (result.page.finalUrl != normalized) {
                        store(result.page.finalUrl + "|" + includeLinks, result.page)
                    }
                    result.page
                }
            }
        }
        slice(page, requested, start, limit)
    }

    private suspend fun fetchPage(startUrl: String, includeLinks: Boolean): PageResult {
        var current = startUrl
        var hops = 0
        try {
            while (true) {
                val request = WebHttp.getRequest(current, FETCH_ACCEPT)
                val call = client.newCall(request)
                val response = WebHttp.execute(call)
                val job = currentCoroutineContext()[Job]
                val cancellation = job?.invokeOnCompletion { call.cancel() }
                try {
                    val code = response.code
                    if (code in 300..399) {
                        val location = response.header("Location")
                        response.close()
                        if (location.isNullOrBlank()) {
                            return PageResult.Failure(code, CONNECTION_MESSAGE)
                        }
                        if (hops >= MAX_REDIRECTS) {
                            return PageResult.Failure(null, "Too many redirects.")
                        }
                        val resolved = current.toHttpUrlOrNull()?.resolve(location)?.toString()
                            ?: return PageResult.Failure(null, INVALID_MESSAGE)
                        current = try {
                            UrlGuard.normalize(resolved)
                        } catch (e: BlockedAddressException) {
                            return PageResult.Failure(null, BLOCKED_MESSAGE)
                        } catch (e: Exception) {
                            return PageResult.Failure(null, INVALID_MESSAGE)
                        }
                        hops++
                        continue
                    }
                    return response.use { handleResponse(it, current, includeLinks) }
                } finally {
                    cancellation?.dispose()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (isBlocked(e)) return PageResult.Failure(null, BLOCKED_MESSAGE)
            return PageResult.Failure(null, mapError(e))
        }
    }

    private suspend fun handleResponse(
        response: Response,
        finalUrl: String,
        includeLinks: Boolean,
    ): PageResult {
        val code = response.code
        if (code == 204) return PageResult.Failure(code, "The page returned no content (HTTP 204).")
        if (code !in 200..299) return PageResult.Failure(code, statusMessage(code))

        val header = response.header("Content-Type").orEmpty()
        val mime = header.substringBefore(';').trim().lowercase(Locale.US)
        val charsetName = parseCharset(header)

        val source = response.body.source()
        val buffer = Buffer()
        val readLimit = MAX_BODY_BYTES + 1L
        while (buffer.size < readLimit) {
            val read = source.read(buffer, minOf(8192L, readLimit - buffer.size))
            if (read == -1L) break
        }
        val raw = buffer.readByteArray()
        val oversized = raw.size > MAX_BODY_BYTES
        val bytes = if (oversized) raw.copyOf(MAX_BODY_BYTES) else raw

        val notes = mutableListOf<String>()
        if (oversized) notes.add(SIZE_NOTE)

        return when (classify(mime, bytes)) {
            ContentKind.BINARY -> PageResult.Failure(
                code,
                "Unsupported content type ${mime.ifBlank { "application/octet-stream" }}. " +
                    "For files, download them with bash (wget) into the workspace.",
            )

            ContentKind.HTML -> {
                val safeCharset = charsetName?.takeIf { isSupportedCharset(it) }
                val extracted = withContext(Dispatchers.Default) {
                    HtmlTextExtractor.extract(bytes, safeCharset, finalUrl, includeLinks)
                }
                if (extracted.text.length < 200) notes.add(LITTLE_TEXT_NOTE)
                PageResult.Success(
                    CachedPage(
                        finalUrl = finalUrl,
                        statusCode = code,
                        contentType = mime.ifBlank { "text/html" },
                        title = extracted.title,
                        text = extracted.text,
                        note = notes.takeIf { it.isNotEmpty() }?.joinToString(" "),
                        at = System.currentTimeMillis(),
                    ),
                )
            }

            ContentKind.TEXT -> {
                val text = String(bytes, charsetOrUtf8(charsetName))
                PageResult.Success(
                    CachedPage(
                        finalUrl = finalUrl,
                        statusCode = code,
                        contentType = mime.ifBlank { "text/plain" },
                        title = "",
                        text = text,
                        note = notes.takeIf { it.isNotEmpty() }?.joinToString(" "),
                        at = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun slice(page: CachedPage, requestedUrl: String, start: Int, maxChars: Int): String {
        val total = page.text.length
        if (start >= total) return pastEndJson(requestedUrl, page, total)

        val end = minOf(total, start + maxChars)
        var cut = end
        if (end < total) {
            val window = end - start
            val floor = end - maxOf(1, window / 10)
            for (index in end - 1 downTo floor) {
                val char = page.text[index]
                if (char == '\n' || char == ' ') {
                    cut = index + 1
                    break
                }
            }
        }

        var truncated = cut < total
        var content = page.text.substring(start, cut)
        var nextStart = cut
        while (true) {
            val json = successJson(
                requestedUrl = requestedUrl,
                page = page,
                start = start,
                total = total,
                content = content,
                truncated = truncated,
                nextStart = if (truncated) nextStart else null,
            )
            if (json.utf8Size() <= MAX_OUTPUT_BYTES) return json
            val length = cut - start
            if (length <= 1) return json
            cut = start + maxOf(1, (length * 9) / 10)
            truncated = cut < total
            content = page.text.substring(start, cut)
            nextStart = cut
        }
    }

    private fun successJson(
        requestedUrl: String,
        page: CachedPage,
        start: Int,
        total: Int,
        content: String,
        truncated: Boolean,
        nextStart: Int?,
    ): String {
        val root = JSONObject()
        root.put("tool", "web_fetch")
        root.put("url", requestedUrl)
        if (page.finalUrl != requestedUrl) root.put("final_url", page.finalUrl)
        root.put("status_code", page.statusCode)
        root.put("content_type", page.contentType)
        root.put("title", page.title)
        root.put("content", content)
        root.put("start_index", start)
        root.put("total_chars", total)
        root.put("truncated", truncated)
        if (nextStart != null) root.put("next_start_index", nextStart)
        page.note?.let { root.put("note", it) }
        return root.toString()
    }

    private fun pastEndJson(requestedUrl: String, page: CachedPage, total: Int): String {
        val root = JSONObject()
        root.put("tool", "web_fetch")
        root.put("url", requestedUrl)
        root.put("status_code", page.statusCode)
        root.put("error", "start_index is past the end of the page (total_chars=$total).")
        return root.toString()
    }

    private fun errorJson(url: String, statusCode: Int?, message: String): String {
        val root = JSONObject()
        root.put("tool", "web_fetch")
        root.put("url", url)
        if (statusCode != null) root.put("status_code", statusCode)
        root.put("error", message)
        return root.toString()
    }

    private fun classify(mime: String, bytes: ByteArray): ContentKind {
        if (mime.contains("html") || mime.contains("xhtml")) return ContentKind.HTML
        if (isTextMime(mime)) return ContentKind.TEXT
        if (mime.isEmpty()) {
            if (looksLikeHtml(bytes)) return ContentKind.HTML
            if (hasNulInFirstKb(bytes)) return ContentKind.BINARY
            return ContentKind.TEXT
        }
        return ContentKind.BINARY
    }

    private fun isTextMime(mime: String): Boolean {
        if (mime.isEmpty()) return false
        if (mime.startsWith("text/")) return true
        if (mime == "application/json" || mime == "application/xml") return true
        if (mime.endsWith("+json") || mime.endsWith("+xml")) return true
        return mime == "application/rss+xml" || mime == "application/atom+xml"
    }

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val prefix = String(bytes, 0, minOf(bytes.size, 1024), Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            .lowercase(Locale.US)
        return prefix.startsWith("<!doctype html") || prefix.startsWith("<html")
    }

    private fun hasNulInFirstKb(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 1024)
        for (index in 0 until limit) {
            if (bytes[index] == 0.toByte()) return true
        }
        return false
    }

    private fun parseCharset(header: String): String? =
        CHARSET_REGEX.find(header)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    private fun isSupportedCharset(name: String): Boolean =
        runCatching { Charset.isSupported(name) }.getOrDefault(false)

    private fun charsetOrUtf8(name: String?): Charset {
        if (name.isNullOrBlank()) return Charsets.UTF_8
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    private fun statusMessage(code: Int): String = when {
        code == 401 || code == 403 ->
            "The site refused access (HTTP $code). It may block automated requests or need a login."
        code == 404 -> "Page not found (HTTP 404)."
        code == 429 -> "The site is rate limiting requests (HTTP 429). Try again later."
        code in 500..599 -> "The site had a server error (HTTP $code)."
        else -> "The site returned HTTP $code."
    }

    private fun mapError(error: Throwable): String = when {
        error is UnknownHostException -> DNS_MESSAGE
        error is SocketTimeoutException -> TIMEOUT_MESSAGE
        error is InterruptedIOException -> TIMEOUT_MESSAGE
        error is SSLException -> CERT_MESSAGE
        else -> CONNECTION_MESSAGE
    }

    private fun isBlocked(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is BlockedAddressException) return true
            current = current.cause
            depth++
        }
        return false
    }

    private fun cached(key: String): CachedPage? = synchronized(cache) {
        val entry = cache[key] ?: return@synchronized null
        if (System.currentTimeMillis() - entry.at > CACHE_TTL_MS) {
            cache.remove(key)
            null
        } else {
            entry
        }
    }

    private fun store(key: String, page: CachedPage) {
        if (page.text.length > MAX_CACHE_ENTRY_CHARS) return
        synchronized(cache) {
            cache[key] = page.copy(at = System.currentTimeMillis())
            while (cache.size > CACHE_SIZE) {
                val oldest = cache.keys.firstOrNull() ?: break
                cache.remove(oldest)
            }
        }
    }

    private fun String.utf8Size(): Int = toByteArray(Charsets.UTF_8).size

    private companion object {
        const val MIN_CHARS = 500
        const val MAX_CHARS = 16_000
        const val MAX_REDIRECTS = 5
        const val MAX_BODY_BYTES = 3 * 1024 * 1024
        const val MAX_CACHE_ENTRY_CHARS = 1_000_000
        const val CACHE_SIZE = 10
        const val CACHE_TTL_MS = 5 * 60 * 1_000L
        const val MAX_OUTPUT_BYTES = 20 * 1024

        const val FETCH_ACCEPT =
            "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5"

        const val SIZE_NOTE = "The page was larger than 3 MB, so only the first part was read."
        const val LITTLE_TEXT_NOTE =
            "Very little text was found. The page may need JavaScript, which web_fetch does not run."
        const val INVALID_MESSAGE = "Invalid URL. Use a full http or https address."
        const val BLOCKED_MESSAGE = "Blocked: this address is on a private or local network."
        const val DNS_MESSAGE = "Can't find that site (DNS lookup failed)."
        const val TIMEOUT_MESSAGE = "The page took too long to respond."
        const val CERT_MESSAGE = "The site's HTTPS certificate is not trusted."
        const val CONNECTION_MESSAGE = "Can't reach the site. Check your connection."

        val CHARSET_REGEX = Regex("charset\\s*=\\s*\"?([^;\";\\s]+)", RegexOption.IGNORE_CASE)
    }
}
