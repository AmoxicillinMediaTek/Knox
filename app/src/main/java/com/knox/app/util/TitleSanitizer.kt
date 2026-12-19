package com.knox.app.util

/**
 * Turns the model's answer into a chat title. Pure Kotlin without any Android
 * dependency, so the rules are easy to follow: first non-blank line, no
 * wrapping quotes, no label, no markdown, no trailing punctuation, single
 * spaces and at most [MAX_LENGTH] characters cut at a word boundary.
 *
 * An empty result means the answer was not usable as a title.
 */
object TitleSanitizer {

    const val MAX_LENGTH = 60

    private val WHITESPACE = Regex("\\s+")
    private val LABEL = Regex("^(chat\\s+title|title)\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val LEADING_MARKDOWN = Regex("^[#*>_\\s]+")
    private val TRAILING_PUNCTUATION = Regex("[.!?;:,\u2026]+$")
    private val WRAPPING_QUOTES = Regex("^[\"'\\u201c\\u2018`\\u00ab]+|[\"'\\u201d\\u2019`\\u00bb]+$")

    fun sanitize(raw: String): String {
        val line = raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (line.isEmpty()) return ""

        var value = WRAPPING_QUOTES.replace(line, "").trim()
        value = LABEL.replace(value, "").trim()
        value = LEADING_MARKDOWN.replace(value, "").trim()
        value = TRAILING_PUNCTUATION.replace(value, "").trim()
        value = WHITESPACE.replace(value, " ").trim()
        if (value.isEmpty()) return ""
        return cutAtWordBoundary(value)
    }

    /** Shortens to [MAX_LENGTH] characters, cutting at the last whole word. */
    private fun cutAtWordBoundary(value: String): String {
        if (value.length <= MAX_LENGTH) return value
        val head = value.take(MAX_LENGTH)
        val lastSpace = head.lastIndexOf(' ')
        if (lastSpace <= 0) return head.trim()
        return head.take(lastSpace).trim()
    }
}
