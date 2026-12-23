package com.knox.app.skills

/**
 * Parses the text the user typed into the skill field.
 *
 * It accepts what `npx skills add owner/repo` accepts: a plain
 * `owner/repo`, a GitHub link, a repository with a folder and an optional
 * `--skill` filter. Flags are ignored, the first token that is not a flag is
 * the repository.
 */
object SkillInputParser {

    /** The parsed input, or the reason why it cannot be used. */
    sealed interface Result {
        data class Parsed(
            val source: SkillSource,
            /** The skills the user asked for, empty when all of them are wanted. */
            val only: List<String>,
        ) : Result

        data class Invalid(val message: String) : Result
    }

    private val NAME_PART = Regex("^[A-Za-z0-9._-]+$")

    /** Parses [input] into a source. */
    fun parse(input: String): Result {
        val raw = input.trim()
        if (raw.isEmpty()) return Result.Invalid("Enter a repository like owner/repo.")

        val tokens = tokenize(raw)
        if (tokens.isEmpty()) return Result.Invalid("Enter a repository like owner/repo.")

        val only = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            when {
                token == "--skill" || token == "-s" -> {
                    val value = tokens.getOrNull(index + 1)
                    if (value.isNullOrBlank()) {
                        return Result.Invalid("--skill needs the name of a skill.")
                    }
                    only += value.trim()
                    index += 2
                }

                token.startsWith("--skill=") -> {
                    val value = token.removePrefix("--skill=").trim()
                    if (value.isEmpty()) return Result.Invalid("--skill needs the name of a skill.")
                    only += value
                    index += 1
                }

                // Every other flag is ignored on purpose.
                token.startsWith("-") -> index += 1

                else -> index += 1
            }
        }

        val candidate = repoTokenOrNull(tokens)
            ?: return Result.Invalid("Enter a repository like owner/repo.")
        return parseRepository(candidate, only)
    }

    /** The first token that is not a flag and not a flag value. */
    private fun repoTokenOrNull(tokens: List<String>): String? {
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            when {
                token == "--skill" || token == "-s" -> {
                    index += 2
                    continue
                }

                token.startsWith("-") -> {
                    index += 1
                    continue
                }

                else -> return token
            }
        }
        return null
    }

    /** Splits the input into tokens, keeping quoted parts together. */
    private fun tokenize(raw: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (ch in raw) {
            when {
                quote != null && ch == quote -> {
                    quote = null
                    tokens += current.toString()
                    current.clear()
                }

                quote != null -> current.append(ch)

                ch == '"' || ch == '\'' -> {
                    quote = ch
                    current.clear()
                }

                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.clear()
                    }
                }

                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens.filter { it.isNotBlank() }
    }

    /** Parses a repository reference: `owner/repo`, a link, or a link with a path. */
    fun parseRepository(candidate: String, only: List<String> = emptyList()): Result {
        var value = candidate.trim().trimEnd('/')
        if (value.isEmpty()) return Result.Invalid("Enter a repository like owner/repo.")

        if (value.contains("://") || value.startsWith("git@") || value.contains("@github.com")) {
            return parseLink(value, only)
        }

        // owner/repo, owner/repo/sub/path, owner/repo@skill
        var skillName: String? = null
        val at = value.indexOf('@')
        if (at > 0) {
            val tail = value.substring(at + 1).trim()
            if (tail.isNotEmpty() && !tail.contains('/')) {
                skillName = tail
                value = value.substring(0, at)
            }
        }
        val parts = value.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) {
            return Result.Invalid("Use the format owner/repo, for example vercel-labs/skills.")
        }
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        val path = parts.drop(2).joinToString("/").takeIf { it.isNotBlank() }
        if (!isValidName(owner) || !isValidName(repo)) {
            return Result.Invalid("Use the format owner/repo, for example vercel-labs/skills.")
        }
        return Result.Parsed(
            source = SkillSource(owner = owner, repo = repo, path = path, skillName = skillName),
            only = only + listOfNotNull(skillName),
        )
    }

    /** Parses a GitHub link: `https://github.com/owner/repo` and its tree form. */
    private fun parseLink(value: String, only: List<String>): Result {
        if (value.startsWith("git@") || value.startsWith("ssh://")) {
            return Result.Invalid("SSH isn't supported. Use owner/repo or a GitHub link.")
        }
        var rest = value
        val schemeEnd = value.indexOf("://")
        if (schemeEnd >= 0) {
            rest = value.substring(schemeEnd + 3)
        }
        val slash = rest.indexOf('/')
        if (slash < 0) return Result.Invalid("That link does not point to a GitHub repository.")
        val hostName = rest.substring(0, slash).substringAfter('@')
        val remainder = rest.substring(slash + 1)
        if (!hostName.equals("github.com", ignoreCase = true) &&
            !hostName.equals("www.github.com", ignoreCase = true)
        ) {
            return Result.Invalid("Only GitHub repositories are supported.")
        }
        val segments = remainder.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) {
            return Result.Invalid("That link does not point to a GitHub repository.")
        }
        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (!isValidName(owner) || !isValidName(repo)) {
            return Result.Invalid("Use the format owner/repo, for example vercel-labs/skills.")
        }
        var ref: String? = null
        var path: String? = null
        val tail = segments.drop(2)
        if (tail.isNotEmpty()) {
            when (tail[0]) {
                "tree", "blob" -> {
                    ref = tail.getOrNull(1)
                    path = tail.drop(2).joinToString("/").takeIf { it.isNotBlank() }
                }

                else -> path = tail.joinToString("/")
            }
        }
        return Result.Parsed(
            source = SkillSource(
                owner = owner,
                repo = repo,
                ref = ref?.takeIf { it.isNotBlank() },
                path = path,
                skillName = null,
            ),
            only = only,
        )
    }

    /** Owner and repository names may only use safe characters. */
    private fun isValidName(value: String): Boolean =
        value.isNotEmpty() && value.length <= 100 && NAME_PART.matches(value)
}
