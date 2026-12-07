package com.knox.app.tools

import com.knox.app.util.FileTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The five agent tools, scoped to a single chat workspace. Paths are canonical
 * and must stay inside the workspace (relative or "/workspace/...").
 */
class AgentTools(
    private val workspaceRoot: File,
    private val shell: BashExecutor,
    private val json: Json,
) {

    data class ToolResult(val status: String, val output: String) {
        val ok: Boolean get() = status == "ok"
    }

    @Serializable
    private data class WriteArgs(val path: String, val content: String)

    @Serializable
    private data class ReadArgs(val path: String, val offset: Int? = null, val limit: Int? = null)

    @Serializable
    private data class EditArgs(
        val path: String,
        val oldText: String,
        val newText: String,
        @SerialName("replace_all") val replaceAll: Boolean = false,
    )

    @Serializable
    private data class BashArgs(
        val command: String,
        @SerialName("timeout_seconds") val timeoutSeconds: Int? = null,
    )

    @Serializable
    private data class PresentArgs(val paths: List<String> = emptyList())

    suspend fun executeFromJson(
        toolName: String,
        argsJson: String,
        onOutput: (String) -> Unit = {},
    ): ToolResult = withContext(Dispatchers.IO) {
        try {
            val args = argsJson.ifBlank { "{}" }
            when (toolName) {
                "bash" -> bash(json.decodeFromString<BashArgs>(args), onOutput)
                "read" -> read(json.decodeFromString<ReadArgs>(args))
                "write" -> write(json.decodeFromString<WriteArgs>(args))
                "edit" -> edit(json.decodeFromString<EditArgs>(args))
                "present_files" -> presentFiles(json.decodeFromString<PresentArgs>(args))
                else -> error("Unknown tool: $toolName")
            }
        } catch (e: SerializationException) {
            error("Invalid JSON arguments: ${e.message ?: "could not parse arguments"}")
        } catch (e: IllegalArgumentException) {
            error("Invalid arguments: ${e.message ?: "bad arguments"}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error("Tool failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun bash(args: BashArgs, onOutput: (String) -> Unit): ToolResult {
        if (!shell.ready) {
            return error(
                "Alpine Linux is not installed. Ask the user to download it (the banner on the chat screen or " +
                    "Settings > Linux (Alpine)). read, write and edit still work.",
            )
        }
        if (args.command.isBlank()) return error("Command is empty")
        val timeout = (args.timeoutSeconds ?: 60).coerceIn(1, 300)
        val result = shell.run(workspaceRoot, args.command, timeout, onOutput)
        val text = buildString {
            append(result.output)
            result.error?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append('\n')
                append(it)
            }
            if (isNotEmpty()) append('\n')
            append("exit code ").append(result.exitCode)
            if (result.timedOut) append(" (timed out)")
        }
        return ToolResult(if (result.exitCode == 0 && !result.timedOut) "ok" else "error", capOutput(text))
    }

    private fun read(args: ReadArgs): ToolResult {
        val file = resolveSafeFile(args.path) ?: return error("Path is outside the workspace: ${args.path}")
        if (!file.exists() || !file.isFile) return error("File not found: ${args.path}")
        if (file.length() > MAX_READ_HARD_LIMIT) return error("File is too large to read (max 200 KB): ${args.path}")
        val bytes = runCatching { file.readBytes() }.getOrElse { return error("Could not read file: ${it.message}") }
        if (isBinary(bytes)) return error("Binary file: ${args.path}")

        var text = String(bytes, Charsets.UTF_8)
        val offset = (args.offset ?: 0).coerceAtLeast(0)
        if (offset > 0 || args.limit != null) {
            val lines = text.split("\n")
            val from = offset.coerceIn(0, lines.size)
            val to = if (args.limit != null) (from + args.limit).coerceIn(from, lines.size) else lines.size
            text = lines.subList(from, to).joinToString("\n")
        }
        if (text.length > MAX_READ) {
            text = text.take(MAX_READ) + "\n...[truncated at 200 KB]..."
        }
        return ToolResult("ok", text)
    }

    private fun write(args: WriteArgs): ToolResult {
        val file = resolveSafeFile(args.path) ?: return error("Path is outside the workspace: ${args.path}")
        if (file.isDirectory) return error("Path is a directory: ${args.path}")
        val bytes = args.content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_WRITE) return error("Content too large (max 2 MB)")
        return try {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            ToolResult("ok", "Wrote ${args.path} (${bytes.size} bytes)")
        } catch (t: Throwable) {
            error("Could not write file: ${t.message}")
        }
    }

    private fun edit(args: EditArgs): ToolResult {
        if (args.oldText.isEmpty()) return error("oldText is empty")
        val file = resolveSafeFile(args.path) ?: return error("Path is outside the workspace: ${args.path}")
        if (!file.exists() || !file.isFile) return error("File not found: ${args.path}")
        val text = runCatching { file.readText() }.getOrElse { return error("Could not read file: ${it.message}") }
        val count = countOccurrences(text, args.oldText)
        when {
            count == 0 -> return error("oldText was not found in ${args.path}")
            count > 1 && !args.replaceAll -> return error(
                "oldText occurs $count times in ${args.path}. Provide more context or set replace_all=true.",
            )
        }
        val updated = if (args.replaceAll) {
            text.replace(args.oldText, args.newText)
        } else {
            val index = text.indexOf(args.oldText)
            text.substring(0, index) + args.newText + text.substring(index + args.oldText.length)
        }
        return try {
            file.writeText(updated)
            ToolResult("ok", if (args.replaceAll) "Replaced $count occurrences in ${args.path}" else "Edited ${args.path}")
        } catch (t: Throwable) {
            error("Could not write file: ${t.message}")
        }
    }

    private fun presentFiles(args: PresentArgs): ToolResult {
        if (args.paths.isEmpty()) return error("paths is empty")
        val lines = mutableListOf<String>()
        for (path in args.paths) {
            val file = resolveSafeFile(path) ?: return error("Path is outside the workspace: $path")
            if (!file.exists() || !file.isFile) return error("File not found: $path")
            lines.add("${file.name} • ${file.length()} bytes • ${FileTypes.mimeFor(file.name)}")
        }
        return ToolResult("ok", lines.joinToString("\n") { "Presented: $it" })
    }

    /** Resolves a path to a canonical file inside the workspace, or null. */
    fun resolveSafeFile(rawPath: String): File? {
        val path = rawPath.trim()
        if (path.isEmpty()) return null
        val relative = when {
            path == "/workspace" -> ""
            path.startsWith("/workspace/") -> path.removePrefix("/workspace/")
            path.startsWith("/") -> return null
            else -> path
        }
        if (relative.isEmpty()) return workspaceRoot
        return try {
            val root = workspaceRoot.canonicalFile
            val target = File(workspaceRoot, relative).canonicalFile
            if (target.path == root.path || target.path.startsWith(root.path + File.separator)) target else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun isBinary(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 8000)
        for (i in 0 until limit) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    private fun countOccurrences(text: String, needle: String): Int {
        var count = 0
        var index = text.indexOf(needle)
        while (index >= 0) {
            count++
            index = text.indexOf(needle, index + needle.length)
        }
        return count
    }

    private fun capOutput(text: String): String {
        if (text.length <= MAX_OUTPUT) return text
        val half = MAX_OUTPUT / 2
        return text.take(half) + "\n...[truncated]...\n" + text.takeLast(half)
    }

    private fun error(message: String) = ToolResult("error", message)

    private companion object {
        const val MAX_READ = 200 * 1024
        const val MAX_READ_HARD_LIMIT = 8 * 1024 * 1024L
        const val MAX_WRITE = 2 * 1024 * 1024
        const val MAX_OUTPUT = 20 * 1024
    }
}
