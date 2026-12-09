package com.knox.app.tools

import org.jsoup.Jsoup
import java.net.URLDecoder

/** One organic result returned by a DuckDuckGo HTML result page. */
data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
)

/**
 * Pure HTML parser for the two DuckDuckGo result pages. It never throws: a
 * missing or malformed element is simply skipped.
 */
object DuckDuckGoParser {

    /** https://html.duckduckgo.com/html/ result list. */
    fun parseHtml(html: String): List<WebSearchResult> = runCatching {
        val document = Jsoup.parse(html)
        val results = mutableListOf<WebSearchResult>()
        for (element in document.select("div.result")) {
            if (element.hasClass("result--ad")) continue
            val link = element.selectFirst("a.result__a") ?: continue
            val title = clean(link.text())
            val url = link.attr("href").trim()
            if (title.isEmpty() || url.isEmpty()) continue
            val snippet = clean(element.selectFirst(".result__snippet")?.text().orEmpty())
            results.add(WebSearchResult(title, url, snippet))
        }
        results
    }.getOrDefault(emptyList())

    /** https://lite.duckduckgo.com/lite/ result list. */
    fun parseLite(html: String): List<WebSearchResult> = runCatching {
        val document = Jsoup.parse(html)
        val results = mutableListOf<WebSearchResult>()
        for (link in document.select("a.result-link")) {
            val title = clean(link.text())
            val url = link.attr("href").trim()
            if (title.isEmpty() || url.isEmpty()) continue
            val snippet = clean(
                link.closest("tr")
                    ?.nextElementSibling()
                    ?.selectFirst("td.result-snippet")
                    ?.text()
                    .orEmpty(),
            )
            results.add(WebSearchResult(title, url, snippet))
        }
        results
    }.getOrDefault(emptyList())

    /** True when DuckDuckGo returned its bot-challenge page instead of results. */
    fun isChallenge(html: String): Boolean =
        html.contains("anomaly", ignoreCase = true) || html.contains("challenge", ignoreCase = true)

    /**
     * Turns a DuckDuckGo redirect link into the real target, drops duplicates
     * and keeps only http/https URLs.
     */
    fun cleanResults(raw: List<WebSearchResult>): List<WebSearchResult> {
        val seen = HashSet<String>()
        val cleaned = mutableListOf<WebSearchResult>()
        for (item in raw) {
            val url = normalizeUrl(item.url) ?: continue
            val title = clean(item.title)
            if (title.isEmpty()) continue
            if (!seen.add(url)) continue
            cleaned.add(WebSearchResult(title, url, clean(item.snippet)))
        }
        return cleaned
    }

    fun normalizeUrl(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("//")) value = "https:$value"
        val queryIndex = value.indexOf('?')
        if (queryIndex >= 0 && value.contains("uddg=", ignoreCase = true)) {
            val params = value.substring(queryIndex + 1).split("&")
            for (param in params) {
                val equals = param.indexOf('=')
                if (equals <= 0) continue
                if (!param.substring(0, equals).equals("uddg", ignoreCase = true)) continue
                val decoded = runCatching {
                    URLDecoder.decode(param.substring(equals + 1), "UTF-8")
                }.getOrNull() ?: continue
                if (decoded.isNotBlank()) value = decoded.trim()
            }
        }
        if (value.startsWith("//")) value = "https:$value"
        val lower = value.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return value
    }

    private fun clean(text: String): String = text.replace(WHITESPACE, " ").trim()

    private val WHITESPACE = Regex("\\s+")
}
