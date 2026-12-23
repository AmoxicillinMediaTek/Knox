package com.knox.app.skills

/**
 * The small YAML frontmatter of a `SKILL.md`.
 *
 * Only the two fields the app needs are read: `name` and `description`. The
 * parser is handwritten and forgiving: it accepts plain and quoted values and
 * the `>` and `|` block scalars, and it ignores everything it does not know.
 */
object SkillFrontmatter {

    /** The name and the description of a skill. */
    data class Meta(
        val name: String?,
        val description: String?,
    )

    /** The reserved name of the built-in skill. */
    const val BUILT_IN = "knox"

    /** Parses the frontmatter of a `SKILL.md` file. */
    fun parse(text: String): Meta {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.trimStart().startsWith("---")) return Meta(null, null)
        val lines = normalized.split("\n")
        var index = 0
        while (index < lines.size && lines[index].trim().isEmpty()) index++
        if (index >= lines.size || lines[index].trim() != "---") return Meta(null, null)
        index++
        var name: String? = null
        var description: String? = null
        var pendingKey: String? = null
        val pending = StringBuilder()

        fun flush() {
            val key = pendingKey
            val value = pending.toString().trim()
            pendingKey = null
            pending.setLength(0)
            if (key == null || value.isEmpty()) return
            when (key) {
                "name" -> if (name == null) name = value
                "description" -> if (description == null) description = value
            }
        }

        while (index < lines.size) {
            val line = lines[index]
            if (line.trim() == "---") {
                flush()
                return Meta(name, description)
            }
            if (pendingKey != null && (line.startsWith(" ") || line.startsWith("\t"))) {
                pending.append(line.trim()).append(' ')
                index++
                continue
            }
            flush()
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                index++
                continue
            }
            val colon = trimmed.indexOf(':')
            if (colon <= 0) {
                index++
                continue
            }
            val key = trimmed.substring(0, colon).trim().lowercase()
            val raw = trimmed.substring(colon + 1).trim()
            when {
                raw == ">" || raw == "|" || raw == ">-" || raw == "|-" -> {
                    pendingKey = key
                    pending.setLength(0)
                }

                raw.isEmpty() -> {
                    pendingKey = key
                    pending.setLength(0)
                }

                else -> {
                    when (key) {
                        "name" -> if (name == null) name = unquote(raw)
                        "description" -> if (description == null) description = unquote(raw)
                    }
                }
            }
            index++
        }
        flush()
        return Meta(name, description)
    }

    /** Removes the quotes of a plain or quoted value. */
    private fun unquote(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length >= 2) {
            val first = trimmed.first()
            val last = trimmed.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return trimmed.substring(1, trimmed.length - 1).trim()
            }
        }
        return trimmed
    }

    /**
     * The name of a skill: lowercase, spaces and underscores become dashes and
     * only safe characters are kept. The folder name is the fallback.
     */
    fun normalizeName(raw: String?, fallback: String): String {
        val base = raw?.takeIf { it.isNotBlank() } ?: fallback
        val cleaned = buildString {
            for (ch in base.trim().lowercase()) {
                when {
                    ch.isLetterOrDigit() -> append(ch)
                    ch == ' ' || ch == '_' || ch == '-' -> append('-')
                    else -> append('-')
                }
            }
        }.trim('-').replace(Regex("-+"), "-")
        val valid = cleaned.matches(Regex("^[a-z0-9][a-z0-9-]{0,63}$"))
        return if (valid) cleaned else fallback
    }

    /**
     * The description of a skill: trimmed, with all whitespace collapsed and
     * at most 500 characters long.
     */
    fun normalizeDescription(raw: String?, fallbackText: String): String {
        val base = raw?.takeIf { it.isNotBlank() }
            ?: fallbackText.lineSequence()
                .dropWhile { it.isBlank() || it.trimStart().startsWith("#") }
                .firstOrNull { it.isNotBlank() }
                ?.trim()
            ?: ""
        val collapsed = base.replace(Regex("\\s+"), " ").trim()
        return if (collapsed.length <= 500) collapsed else collapsed.take(500)
    }
}
