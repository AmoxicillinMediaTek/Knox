package com.knox.app.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * DuckDuckGo web search with no API key. The Instant Answer API supplies the
 * optional abstract; the two HTML endpoints supply the real result list.
 * One search runs at a time app-wide, at least one second apart, and repeated
 * queries are cached briefly. Every request is cancelable, so the Stop button
 * aborts an in-flight search.
 */
class WebSearchClient(baseClient: OkHttpClient) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private val searchMutex = Mutex()
    private val paceMutex = Mutex()
    private var lastRequestAt = 0L

    private data class CacheEntry(val value: String, val at: Long)
    private val cache = LinkedHashMap<String, CacheEntry>()

    private data class HttpResponse(val code: Int, val body: String)

    private data class SearchAttempt(
        val results: List<WebSearchResult>,
        val blocked: Boolean,
        val failed: Boolean,
        val succeeded: Boolean,
    )

    private data class InstantAnswer(val text: String, val sourceUrl: String)

    suspend fun search(query: String, maxResults: Int): String = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val limit = maxResults.coerceIn(1, MAX_RESULTS)
        if (trimmed.isEmpty()) return@withContext errorJson("Empty search query.")
        val key = trimmed.lowercase(Locale.US) + "|" + limit
        cached(key)?.let { return@withContext it }
        val result = searchMutex.withLock {
            cached(key) ?: runSearch(trimmed, limit).also { store(key, it) }
        }
        result
    }

    private suspend fun runSearch(query: String, maxResults: Int): String = coroutineScope {
        val instant = async(Dispatchers.IO) { fetchInstantAnswer(query) }

        var blocked = false
        var failed = false
        var succeeded = false

        val html = fetchResults(HTML_ENDPOINT, ::parseHtmlPage, query)
        var results = html.results
        blocked = blocked || html.blocked
        failed = failed || html.failed
        succeeded = succeeded || html.succeeded

        if (results.isEmpty()) {
            val lite = fetchResults(LITE_ENDPOINT, ::parseLitePage, query)
            results = lite.results
            blocked = blocked || lite.blocked
            failed = failed || lite.failed
            succeeded = succeeded || lite.succeeded
        }

        val answer = instant.await()
        val abstractText = answer?.text.orEmpty().take(MAX_ABSTRACT_CHARS)
        val sourceUrl = answer?.sourceUrl.orEmpty()
        results = results.take(maxResults)

        when {
            results.isNotEmpty() || abstractText.isNotBlank() -> buildOkJson(
                query = query,
                abstractText = abstractText,
                sourceUrl = sourceUrl,
                results = results,
                note = null,
            )

            !succeeded && failed -> errorJson(
                if (blocked) {
                    "Search is temporarily blocked by the search engine. Try again later."
                } else {
                    "Can't reach the search engine. Check your connection."
                },
            )

            else -> buildOkJson(
                query = query,
                abstractText = abstractText,
                sourceUrl = sourceUrl,
                results = results,
                note = "No results found. Try different keywords.",
            )
        }
    }

    /** Fetches one HTML endpoint and parses it defensively. */
    private suspend fun fetchResults(
        endpoint: String,
        parser: (String) -> List<WebSearchResult>,
        query: String,
    ): SearchAttempt {
        val request = Request.Builder()
            .url(endpoint)
            .post(FormBody.Builder().add("q", query).build())
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
        return try {
            pace()
            val response = execute(request)
            when {
                response.code == 202 -> SearchAttempt(emptyList(), blocked = true, failed = true, succeeded = false)
                response.code !in 200..299 -> SearchAttempt(emptyList(), blocked = false, failed = true, succeeded = false)
                else -> {
                    val results = DuckDuckGoParser.cleanResults(parser(response.body))
                    if (results.isEmpty() && DuckDuckGoParser.isChallenge(response.body)) {
                        SearchAttempt(emptyList(), blocked = true, failed = true, succeeded = false)
                    } else {
                        SearchAttempt(results, blocked = false, failed = false, succeeded = true)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SearchAttempt(emptyList(), blocked = false, failed = true, succeeded = false)
        }
    }

    private fun parseHtmlPage(html: String): List<WebSearchResult> = DuckDuckGoParser.parseHtml(html)

    private fun parseLitePage(html: String): List<WebSearchResult> = DuckDuckGoParser.parseLite(html)

    private suspend fun fetchInstantAnswer(query: String): InstantAnswer? {
        val url = INSTANT_ANSWER_ENDPOINT +
            URLEncoder.encode(query, "UTF-8") +
            "&format=json&no_html=1&skip_disambig=1"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
            .header("Accept", "application/json")
            .build()
        return try {
            pace()
            val response = execute(request)
            if (response.code !in 200..299 || response.body.isBlank()) return null
            val obj = JSONObject(response.body)
            val text = firstNonBlank(
                obj.text("AbstractText"),
                obj.text("Answer"),
                obj.text("Definition"),
            )
            InstantAnswer(text = text, sourceUrl = obj.text("AbstractURL"))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
    }

    private suspend fun execute(request: Request): HttpResponse {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isCancelled) {
                        response.close()
                        return
                    }
                    runCatching {
                        response.use {
                            HttpResponse(it.code, it.body?.string().orEmpty())
                        }
                    }.onSuccess { continuation.resume(it) }
                        .onFailure {
                            if (!continuation.isCancelled) continuation.resumeWithException(it)
                        }
                }
            })
        }
    }

    /** Keeps request starts at least one second apart across the app. */
    private suspend fun pace() = paceMutex.withLock {
        val now = System.currentTimeMillis()
        val wait = MIN_REQUEST_INTERVAL_MS - (now - lastRequestAt)
        if (wait > 0) delay(wait)
        lastRequestAt = System.currentTimeMillis()
    }

    private fun buildOkJson(
        query: String,
        abstractText: String,
        sourceUrl: String,
        results: List<WebSearchResult>,
        note: String?,
    ): String {
        fun build(list: List<WebSearchResult>, snippetLimit: Int): String {
            val root = JSONObject()
            root.put("tool", "web_search")
            root.put("query", query)
            root.put("abstract", abstractText)
            root.put("source_url", sourceUrl)
            val array = JSONArray()
            for (result in list) {
                val item = JSONObject()
                item.put("title", result.title)
                item.put("url", result.url)
                item.put(
                    "snippet",
                    if (snippetLimit > 0) result.snippet.take(snippetLimit) else result.snippet,
                )
                array.put(item)
            }
            root.put("results", array)
            if (note != null) root.put("note", note)
            return root.toString()
        }

        var list = results
        var json = build(list, 0)
        if (json.utf8Size() <= MAX_OUTPUT_BYTES) return json

        json = build(list, SHORT_SNIPPET_CHARS)
        if (json.utf8Size() <= MAX_OUTPUT_BYTES) return json

        while (list.isNotEmpty()) {
            list = list.dropLast(1)
            json = build(list, SHORT_SNIPPET_CHARS)
            if (json.utf8Size() <= MAX_OUTPUT_BYTES) return json
        }

        val shortenedAbstract = abstractText.take(FALLBACK_ABSTRACT_CHARS)
        val compact = JSONObject()
        compact.put("tool", "web_search")
        compact.put("query", query)
        compact.put("abstract", shortenedAbstract)
        compact.put("source_url", sourceUrl)
        compact.put("results", JSONArray())
        if (note != null) compact.put("note", note)
        return compact.toString()
    }

    private fun errorJson(message: String): String =
        JSONObject().put("error", message).toString()

    private fun cached(key: String): String? = synchronized(cache) {
        val entry = cache[key] ?: return@synchronized null
        if (System.currentTimeMillis() - entry.at > CACHE_TTL_MS) {
            cache.remove(key)
            null
        } else {
            entry.value
        }
    }

    private fun store(key: String, value: String) = synchronized(cache) {
        cache[key] = CacheEntry(value, System.currentTimeMillis())
        while (cache.size > CACHE_SIZE) {
            val oldest = cache.keys.firstOrNull() ?: break
            cache.remove(oldest)
        }
    }

    private fun JSONObject.text(key: String): String {
        val value = opt(key) ?: return ""
        if (value === JSONObject.NULL) return ""
        return value.toString().replace(WHITESPACE, " ").trim()
    }

    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() }.orEmpty()

    private fun String.utf8Size(): Int = toByteArray(Charsets.UTF_8).size

    private companion object {
        const val HTML_ENDPOINT = "https://html.duckduckgo.com/html/"
        const val LITE_ENDPOINT = "https://lite.duckduckgo.com/lite/"
        const val INSTANT_ANSWER_ENDPOINT = "https://api.duckduckgo.com/?q="

        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        const val ACCEPT_LANGUAGE = "en-US,en;q=0.8"

        const val MIN_REQUEST_INTERVAL_MS = 1_000L
        const val CACHE_TTL_MS = 10 * 60 * 1_000L
        const val CACHE_SIZE = 20

        const val MAX_RESULTS = 10
        const val MAX_OUTPUT_BYTES = 20 * 1024
        const val MAX_ABSTRACT_CHARS = 2_000
        const val SHORT_SNIPPET_CHARS = 160
        const val FALLBACK_ABSTRACT_CHARS = 400

        val WHITESPACE = Regex("\\s+")
    }
}
