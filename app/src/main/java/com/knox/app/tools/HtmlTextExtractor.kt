package com.knox.app.tools

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream

/**
 * Turns an HTML page into readable text with jsoup. Headings, paragraphs,
 * lists, quotes, code and tables keep their structure; navigation, forms and
 * other chrome are removed. Links are written as markdown only when asked.
 */
object HtmlTextExtractor {

    data class Extracted(val title: String, val text: String)

    fun extract(
        html: ByteArray,
        charsetName: String?,
        baseUrl: String,
        includeLinks: Boolean,
    ): Extracted {
        val document = Jsoup.parse(ByteArrayInputStream(html), charsetName, baseUrl)
        document.select(REMOVE_SELECTOR).remove()

        val title = document.title().trim().ifBlank {
            document.selectFirst("h1")?.text()?.trim().orEmpty()
        }

        val candidate = document.selectFirst("article")
            ?: document.selectFirst("main")
            ?: document.selectFirst("[role=main]")
        val root = if (candidate != null && candidate.text().length >= 300) {
            candidate
        } else {
            document.body() ?: candidate
        }

        val raw = if (root != null) {
            renderChildren(root, includeLinks = includeLinks, depth = 0)
        } else {
            ""
        }
        return Extracted(title = title, text = cleanup(raw))
    }

    private fun renderChildren(element: Element, includeLinks: Boolean, depth: Int): String {
        val builder = StringBuilder()
        for (node in element.childNodes()) {
            builder.append(renderNode(node, includeLinks, depth))
        }
        return builder.toString()
    }

    private fun renderNode(node: Node, includeLinks: Boolean, depth: Int): String = when (node) {
        is TextNode -> node.text().replace(WHITESPACE, " ")
        is Element -> renderElement(node, includeLinks, depth)
        else -> ""
    }

    private fun renderElement(element: Element, includeLinks: Boolean, depth: Int): String {
        val tag = element.tagName().lowercase()
        if (tag in SKIP_TAGS) return ""
        return when {
            tag == "br" -> "\n"
            tag == "hr" -> "\n\n---\n\n"
            tag == "pre" -> {
                val code = element.wholeText().trim('\n')
                "\n\n```\n$code\n```\n\n"
            }
            tag == "code" -> "`${element.text().trim()}`"
            tag == "a" -> renderLink(element, includeLinks)
            tag in HEADINGS -> {
                val level = tag.substring(1).toIntOrNull()?.coerceIn(1, 6) ?: 1
                "\n\n" + "#".repeat(level) + " " + inline(element, includeLinks) + "\n\n"
            }
            tag == "ul" -> "\n\n" + renderList(element, ordered = false, includeLinks, depth) + "\n\n"
            tag == "ol" -> "\n\n" + renderList(element, ordered = true, includeLinks, depth) + "\n\n"
            tag == "li" -> inline(element, includeLinks)
            tag == "blockquote" -> "\n\n" + prefixQuote(renderChildren(element, includeLinks, depth)) + "\n\n"
            tag == "table" -> "\n\n" + renderTable(element, includeLinks) + "\n\n"
            tag in BLOCK_TAGS -> "\n\n" + renderChildren(element, includeLinks, depth) + "\n\n"
            else -> renderChildren(element, includeLinks, depth)
        }
    }

    private fun inline(element: Element, includeLinks: Boolean): String =
        renderChildren(element, includeLinks, 0).replace(WHITESPACE, " ").trim()

    private fun renderLink(element: Element, includeLinks: Boolean): String {
        val text = element.text().trim()
        if (!includeLinks) return text
        val rawHref = element.attr("href").trim()
        if (rawHref.isEmpty() || rawHref.startsWith("#")) return text
        val lower = rawHref.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            return text
        }
        val absolute = element.absUrl("href").trim()
        if (absolute.isEmpty()) return text
        val absoluteLower = absolute.lowercase()
        if (!absoluteLower.startsWith("http://") && !absoluteLower.startsWith("https://")) return text
        return if (text.isEmpty()) "" else "[$text]($absolute)"
    }

    private fun renderList(
        element: Element,
        ordered: Boolean,
        includeLinks: Boolean,
        depth: Int,
    ): String {
        val builder = StringBuilder()
        val items = element.children().filter { it.tagName().equals("li", ignoreCase = true) }
        items.forEachIndexed { index, item ->
            val own = StringBuilder()
            for (child in item.childNodes()) {
                if (child is Element && child.tagName().lowercase() in LIST_TAGS) continue
                own.append(renderNode(child, includeLinks, depth + 1))
            }
            val text = own.toString().replace(MULTI_LINE, "\n").trim()
            val indent = "  ".repeat(depth)
            val marker = if (ordered) "${index + 1}. " else "- "
            val lines = text.split('\n')
            builder.append(indent).append(marker).append(lines.firstOrNull().orEmpty()).append('\n')
            for (line in lines.drop(1)) {
                if (line.isBlank()) continue
                builder.append(indent).append("  ").append(line).append('\n')
            }
            for (nested in item.children().filter { it.tagName().lowercase() in LIST_TAGS }) {
                builder.append(renderList(nested, nested.tagName().equals("ol", true), includeLinks, depth + 1))
                builder.append('\n')
            }
        }
        return builder.toString().trimEnd()
    }

    private fun renderTable(table: Element, includeLinks: Boolean): String {
        val builder = StringBuilder()
        for (row in table.select("tr")) {
            val cells = row.children().filter {
                it.tagName().equals("td", true) || it.tagName().equals("th", true)
            }
            if (cells.isEmpty()) continue
            val line = cells.joinToString(" | ") { inline(it, includeLinks) }
            if (line.isNotBlank()) builder.append(line).append('\n')
        }
        return builder.toString().trimEnd()
    }

    private fun prefixQuote(text: String): String =
        text.trim().split('\n').joinToString("\n") { line ->
            if (line.isBlank()) ">" else "> $line"
        }

    private fun cleanup(raw: String): String {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val builder = StringBuilder()
        var inFence = false
        for (line in lines) {
            if (line.trimStart().startsWith("```")) {
                inFence = !inFence
                builder.append(line.trimEnd()).append('\n')
                continue
            }
            if (inFence) {
                builder.append(line).append('\n')
                continue
            }
            val leading = line.takeWhile { it == ' ' || it == '\t' }
            val rest = line.substring(leading.length).replace(SPACES, " ").trimEnd()
            builder.append(leading).append(rest).append('\n')
        }
        return builder.toString().replace(BLANK_LINES, "\n\n").trim()
    }

    private val REMOVE_SELECTOR = listOf(
        "script", "style", "noscript", "template", "svg", "canvas", "iframe", "form",
        "button", "nav", "footer", "aside", "[role=navigation]", "[role=banner]",
        "[role=contentinfo]", "[role=complementary]", "[aria-hidden=true]",
    ).joinToString(", ")

    private val SKIP_TAGS = setOf(
        "img", "picture", "source", "track", "video", "audio", "object", "embed",
        "math", "input", "select", "textarea", "option", "link", "meta", "base",
    )

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "main", "header", "hgroup", "address",
        "dl", "dt", "dd", "figcaption", "details", "summary", "fieldset", "legend",
        "center", "tfoot", "thead", "tbody", "caption",
    )

    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    private val LIST_TAGS = setOf("ul", "ol")

    private val WHITESPACE = Regex("[ \\t\\n\\r\\u000C]+")
    private val SPACES = Regex("[ \\t]+")
    private val MULTI_LINE = Regex("\n{2,}")
    private val BLANK_LINES = Regex("\n{3,}")
}
