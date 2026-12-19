package com.knox.app.ide

import kotlinx.serialization.json.Json
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * Cheap built-in checks: JSON, XML, YAML tab indentation, merge conflict
 * markers, conservative bracket balancing, and diagnostics parsed from the
 * last run output. Not a language server.
 */
object IdeDiagnostics {
    const val MAX_CHECK_CHARS = 1_000_000

    private val strictJson = Json {
        isLenient = false
        ignoreUnknownKeys = false
    }

    fun check(fileName: String, text: String): List<IdeProblem> {
        if (text.length > MAX_CHECK_CHARS) return emptyList()
        val problems = mutableListOf<IdeProblem>()
        checkMergeMarkers(fileName, text, problems)
        val ext = extension(fileName)
        if (ext == "json" && !fileName.equals("tsconfig.json", true) &&
            !fileName.endsWith(".jsonc", true) && !fileName.endsWith(".json5", true)
        ) {
            checkJson(fileName, text, problems)
        }
        if (ext in setOf("xml", "svg", "xsd", "plist") || fileName.equals("AndroidManifest.xml", true)) {
            checkXml(fileName, text, problems)
        }
        if (ext == "yaml" || ext == "yml") {
            checkYaml(fileName, text, problems)
        }
        bracketProblems(fileName, text)?.let { problems.addAll(it) }
        return problems
    }

    private fun extension(name: String): String =
        name.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private fun checkMergeMarkers(
        fileName: String,
        text: String,
        out: MutableList<IdeProblem>,
    ) {
        var lineNo = 1
        var index = 0
        while (index <= text.length) {
            val end = text.indexOf('\n', index).let { if (it < 0) text.length else it }
            val line = text.substring(index, end)
            if (line.startsWith("<<<<<<< ") || line.startsWith("=======") || line.startsWith(">>>>>>> ")) {
                out.add(
                    IdeProblem(
                        filePath = fileName,
                        line = lineNo,
                        column = 1,
                        severity = IdeSeverity.ERROR,
                        message = "Unresolved merge conflict",
                        source = "Merge",
                    ),
                )
            }
            if (end >= text.length) break
            index = end + 1
            lineNo++
        }
    }

    private fun checkJson(
        fileName: String,
        text: String,
        out: MutableList<IdeProblem>,
    ) {
        try {
            strictJson.parseToJsonElement(text)
        } catch (t: Throwable) {
            val message = (t.message ?: "Invalid JSON").lineSequence().firstOrNull().orEmpty()
            val position = positionOfOffset(text, offsetFromMessage(message))
            out.add(
                IdeProblem(
                    filePath = fileName,
                    line = position.first,
                    column = position.second,
                    severity = IdeSeverity.ERROR,
                    message = message.take(300),
                    source = "JSON",
                ),
            )
        }
    }

    private fun offsetFromMessage(message: String): Int? {
        Regex("offset (\\d+)").find(message)?.let { return it.groupValues[1].toIntOrNull() }
        Regex("at position (\\d+)").find(message)?.let { return it.groupValues[1].toIntOrNull() }
        return null
    }

    private fun positionOfOffset(text: String, offset: Int?): Pair<Int, Int> {
        if (offset == null) return 1 to 1
        val end = offset.coerceIn(0, text.length)
        var line = 1
        var column = 1
        for (i in 0 until end) {
            if (text[i] == '\n') {
                line++
                column = 1
            } else {
                column++
            }
        }
        return line to column
    }

    private fun checkXml(
        fileName: String,
        text: String,
        out: MutableList<IdeProblem>,
    ) {
        try {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
            runCatching {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            }
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            runCatching {
                factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            }
            val parser = factory.newSAXParser()
            val handler = object : DefaultHandler() {
                override fun error(e: SAXParseException) = throw e
                override fun fatalError(e: SAXParseException) = throw e
            }
            parser.parse(InputSource(StringReader(text)), handler)
        } catch (e: SAXParseException) {
            out.add(
                IdeProblem(
                    filePath = fileName,
                    line = e.lineNumber.coerceAtLeast(1),
                    column = e.columnNumber.coerceAtLeast(1),
                    severity = IdeSeverity.ERROR,
                    message = (e.message ?: "Invalid XML").take(300),
                    source = "XML",
                ),
            )
        } catch (_: Throwable) {
            // No line information: do not guess.
        }
    }

    private fun checkYaml(
        fileName: String,
        text: String,
        out: MutableList<IdeProblem>,
    ) {
        var lineNo = 1
        var index = 0
        while (index <= text.length) {
            val end = text.indexOf('\n', index).let { if (it < 0) text.length else it }
            val line = text.substring(index, end)
            var leading = 0
            while (leading < line.length && (line[leading] == ' ' || line[leading] == '\t')) leading++
            val tab = line.indexOf('\t', 0)
            if (tab in 0 until leading) {
                out.add(
                    IdeProblem(
                        filePath = fileName,
                        line = lineNo,
                        column = tab + 1,
                        severity = IdeSeverity.ERROR,
                        message = "Tab character in indentation",
                        source = "YAML",
                    ),
                )
            }
            if (end >= text.length) break
            index = end + 1
            lineNo++
        }
    }

    // ------------------------------------------------------------- brackets

    private data class BracketLang(
        val slashComments: Boolean = true,
        val hashComments: Boolean = false,
        val backtickStrings: Boolean = false,
        val cLike: Boolean = false,
        val jsLike: Boolean = false,
    )

    private fun bracketLang(fileName: String): BracketLang? {
        val name = fileName.substringAfterLast('/')
        val ext = extension(fileName)
        return when {
            ext in setOf("kt", "kts", "java", "cs") -> BracketLang(cLike = ext == "cs")
            ext in setOf("c", "cc", "cpp", "cxx", "h", "hpp") -> BracketLang(cLike = true)
            ext in setOf("go", "rs", "swift") -> BracketLang(cLike = ext == "swift")
            ext == "php" -> BracketLang(hashComments = true)
            ext in setOf("js", "mjs", "cjs", "ts", "tsx", "jsx") ->
                BracketLang(backtickStrings = true, jsLike = true)
            ext in setOf("json", "jsonc", "json5") || name.equals("tsconfig.json", true) ->
                BracketLang()
            ext == "py" -> BracketLang(hashComments = true)
            else -> null
        }
    }

    private data class BracketOpen(val ch: Char, val line: Int, val column: Int)

    /** Null means "skip this file silently" because the lexer saw something ambiguous. */
    private fun bracketProblems(fileName: String, text: String): List<IdeProblem>? {
        val lang = bracketLang(fileName) ?: return null
        val stack = ArrayDeque<BracketOpen>()
        val problems = mutableListOf<IdeProblem>()
        var i = 0
        var line = 1
        var column = 1
        var atLineStart = true
        var lastSignificant = ' '

        fun add(ch: Char, msg: String, atLine: Int, atColumn: Int) {
            if (problems.size >= 50) return
            problems.add(
                IdeProblem(
                    filePath = fileName,
                    line = atLine,
                    column = atColumn,
                    severity = IdeSeverity.WARNING,
                    message = msg,
                    source = "Brackets",
                ),
            )
        }

        fun skipToNewline() {
            while (i < text.length && text[i] != '\n') {
                i++
                column++
            }
        }

        while (i < text.length) {
            val ch = text[i]
            if (ch == '\n') {
                i++
                line++
                column = 1
                atLineStart = true
                continue
            }
            if (ch == ' ' || ch == '\t') {
                i++
                column++
                continue
            }
            if (lang.cLike && atLineStart && ch == '#') return null
            atLineStart = false

            if (lang.slashComments && ch == '/' && i + 1 < text.length) {
                val next = text[i + 1]
                if (next == '/') {
                    skipToNewline()
                    continue
                }
                if (next == '*') {
                    i += 2
                    column += 2
                    var closed = false
                    while (i < text.length) {
                        if (text[i] == '\n') {
                            line++
                            column = 1
                        } else {
                            column++
                        }
                        if (text[i] == '*' && i + 1 < text.length && text[i + 1] == '/') {
                            i += 2
                            column++
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) return null
                    continue
                }
            }
            if (lang.hashComments && ch == '#') {
                skipToNewline()
                continue
            }
            if (lang.jsLike && ch == '/' && (lastSignificant == ' ' || lastSignificant in "(=,[!&|?:;{}")) {
                // Could be a regular expression literal: stop silently.
                return null
            }
            if (ch == '"' && i + 2 < text.length && text[i + 1] == '"' && text[i + 2] == '"') {
                return null
            }
            if (ch == '\'' && i + 2 < text.length && text[i + 1] == '\'' && text[i + 2] == '\'') {
                return null
            }
            if (ch == '`') {
                if (!lang.backtickStrings) return null
                var j = i + 1
                var closed = false
                while (j < text.length) {
                    if (text[j] == '\\') {
                        j += 2
                        continue
                    }
                    if (text[j] == '`') {
                        closed = true
                        break
                    }
                    if (text[j] == '$' && j + 1 < text.length && text[j + 1] == '{') return null
                    j++
                }
                if (!closed) return null
                // Count consumed characters; a template literal may span lines.
                var k = i
                while (k <= j) {
                    if (text[k] == '\n') {
                        line++
                        column = 1
                    } else {
                        column++
                    }
                    k++
                }
                i = j + 1
                lastSignificant = '`'
                continue
            }
            if (ch == '"' || ch == '\'') {
                val previous = text.getOrNull(i - 1)
                if (previous != null && (previous.isLetterOrDigit() || previous == '_' || previous == '@')) {
                    return null
                }
                var j = i + 1
                var closed = false
                while (j < text.length) {
                    val current = text[j]
                    if (current == '\\') {
                        j += 2
                        continue
                    }
                    if (current == ch) {
                        closed = true
                        break
                    }
                    if (current == '\n') return null
                    if (current == '$' && j + 1 < text.length && text[j + 1] == '{') return null
                    j++
                }
                if (!closed) return null
                column += (j + 1 - i)
                i = j + 1
                lastSignificant = ch
                continue
            }
            val expected = when (ch) {
                ')' -> '('
                ']' -> '['
                '}' -> '{'
                else -> null
            }
            if (ch == '(' || ch == '[' || ch == '{') {
                stack.addLast(BracketOpen(ch, line, column))
            } else if (expected != null) {
                val top = stack.removeLastOrNull()
                if (top == null) {
                    add(ch, "Unmatched '$ch'", line, column)
                } else if (top.ch != expected) {
                    add(ch, "Mismatched '$ch' for '${top.ch}'", line, column)
                }
            }
            lastSignificant = ch
            i++
            column++
        }
        if (stack.isNotEmpty()) {
            stack.takeLast(20).forEach { open ->
                add(open.ch, "Unclosed '${open.ch}'", open.line, open.column)
            }
        }
        return problems
    }

    // ---------------------------------------------------------- build output

    private val buildPattern = Regex(
        """^(.+?):(\d+)(?::(\d+))?:\s*(error|warning):\s*(.+)$""",
    )
    private val pythonFilePattern = Regex("""File "([^"]+)", line (\d+)""")

    fun parseBuildOutput(output: String, root: File): Map<String, List<IdeProblem>> {
        val result = LinkedHashMap<String, MutableList<IdeProblem>>()
        val lines = output.split('\n')
        fun add(rawPath: String, line: Int, column: Int, severity: IdeSeverity, message: String) {
            val path = resolveProjectPath(root, rawPath) ?: return
            val list = result.getOrPut(path) { mutableListOf() }
            if (list.size >= 400) return
            list.add(
                IdeProblem(
                    filePath = path,
                    line = line.coerceAtLeast(1),
                    column = column.coerceAtLeast(1),
                    severity = severity,
                    message = message.trim().take(300),
                    source = "Build",
                ),
            )
        }
        lines.forEachIndexed { index, raw ->
            val line = raw.trimEnd('\r')
            buildPattern.matchEntire(line)?.let { match ->
                val path = match.groupValues[1].trim()
                if (path.contains("://")) return@let
                val lineNo = match.groupValues[2].toIntOrNull() ?: return@let
                val col = match.groupValues[3].toIntOrNull() ?: 1
                val severity = if (match.groupValues[4] == "error") IdeSeverity.ERROR else IdeSeverity.WARNING
                add(path, lineNo, col, severity, match.groupValues[5])
                return@forEachIndexed
            }
            val python = pythonFilePattern.find(line) ?: return@forEachIndexed
            val path = python.groupValues[1]
            val lineNo = python.groupValues[2].toIntOrNull() ?: return@forEachIndexed
            val next = lines.drop(index + 1).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (next.isNotEmpty()) {
                add(path, lineNo, 1, IdeSeverity.ERROR, next)
            }
        }
        return result
    }

    /** Repo-relative path when the output path resolves to an existing project file. */
    private fun resolveProjectPath(root: File, raw: String): String? {
        val value = projectRelative(root, raw) ?: return null
        val file = ProjectFiles.resolve(root, value) ?: return null
        if (!file.isFile) return null
        return value
    }

    /**
     * The project-relative path of a path printed by a build or a run. Handles
     * "./relative", "/workspace/relative" and absolute paths inside the
     * project. Returns null for anything outside the project.
     */
    fun projectRelative(root: File, raw: String): String? {
        var value = raw.trim().replace('\\', '/')
        if (value.isEmpty()) return null
        val rootPath = runCatching { root.canonicalFile.path }.getOrDefault(root.absolutePath)
        if (value.startsWith("/workspace/")) value = value.removePrefix("/workspace/")
        if (value.startsWith("./")) value = value.removePrefix("./")
        if (value.startsWith(rootPath + "/")) value = value.removePrefix(rootPath + "/")
        if (value.startsWith("/")) return null
        if (value.split('/').any { it == ".." || it == ".git" }) return null
        return value
    }

    /** The file a printed path points at, or null when it is outside the project. */
    fun resolveProjectFile(root: File, raw: String): File? {
        val value = projectRelative(root, raw) ?: return null
        val file = ProjectFiles.resolve(root, value) ?: return null
        return if (file.isFile) file else null
    }
}