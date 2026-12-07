package com.knox.app.workspace

import android.content.Context
import java.io.File

/**
 * Owns per-chat workspace folders under filesDir/workspaces. Every tool path is
 * resolved (and canonicalised) through here so nothing can escape its chat.
 */
class WorkspaceManager(context: Context) {

    private val appContext = context.applicationContext
    val root: File = File(appContext.filesDir, "workspaces")

    fun sanitizeTitle(title: String): String {
        val cleaned = buildString {
            for (ch in title) {
                append(
                    if (ch.isLetterOrDigit() || ch == ' ' || ch == '.' || ch == '-' || ch == '_') ch else '_',
                )
            }
        }.trim().take(40)
        return cleaned.ifBlank { "chat" }
    }

    fun dirNameFor(title: String, chatId: Long): String =
        "${sanitizeTitle(title)}-${chatId.toString().take(6)}"

    /** Returns the canonical folder for [dirName] only if it is inside [root]. */
    fun dirFor(dirName: String): File? {
        if (dirName.isBlank()) return null
        return try {
            val rootCanonical = root.canonicalFile
            val target = File(root, dirName).canonicalFile
            if (target.path == rootCanonical.path ||
                target.path.startsWith(rootCanonical.path + File.separator)
            ) {
                target
            } else {
                null
            }
        } catch (t: Throwable) {
            null
        }
    }

    /** Creates (if needed) and returns the workspace folder for a chat. */
    fun ensureWorkspace(chatId: Long, title: String, existingDirName: String): File? {
        if (!root.exists()) root.mkdirs()
        val dirName = existingDirName.ifBlank { dirNameFor(title, chatId) }
        val dir = dirFor(dirName) ?: return null
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun delete(dirName: String) {
        if (dirName.isBlank()) return
        val dir = dirFor(dirName) ?: return
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return
        if (dir.path == rootCanonical.path) return
        dir.deleteRecursively()
    }

    fun deleteAll() {
        root.deleteRecursively()
        root.mkdirs()
    }

    fun totalSize(): Long = runCatching { root.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        .getOrDefault(0L)
}
