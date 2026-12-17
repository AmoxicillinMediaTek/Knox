package com.knox.app.workspace

import com.knox.app.data.db.ChatDao
import java.io.File

/**
 * The single workspace path resolver. Every tool, file card, viewer, share and
 * save resolves paths through here so `/workspace/...`, relative paths and
 * canonical containment behave the same everywhere. Missing workspace folders
 * are created lazily for an existing chat; negative existence is never cached.
 */
object WorkspaceFiles {
    @Volatile private var manager: WorkspaceManager? = null
    @Volatile private var chatDao: ChatDao? = null

    fun init(workspaceManager: WorkspaceManager, dao: ChatDao) {
        manager = workspaceManager
        chatDao = dao
    }

    suspend fun workspaceFor(chatId: Long): File? {
        if (chatId <= 0L) return null
        val manager = manager ?: return null
        val dao = chatDao ?: return null
        val chat = dao.getById(chatId) ?: return null
        val dir = manager.ensureWorkspace(chat.id, chat.title, chat.workspaceDirName) ?: return null
        if (chat.workspaceDirName.isBlank()) dao.setWorkspaceDirName(chat.id, dir.name)
        return dir
    }

    /** Resolves [rawPath] inside the chat's workspace, or null when outside/missing chat. */
    suspend fun resolve(chatId: Long, rawPath: String): File? {
        val workspace = workspaceFor(chatId) ?: return null
        return resolveIn(workspace, rawPath)
    }

    /** Pure path resolution against an already known workspace folder. */
    fun resolveIn(workspace: File, rawPath: String): File? {
        val path = rawPath.trim()
        if (path.isEmpty()) return null
        val normalized = path.replace('\\', '/')
        val relative = when {
            normalized == "/workspace" || normalized == "workspace" -> ""
            normalized.startsWith("/workspace/") -> normalized.removePrefix("/workspace/")
            normalized.startsWith("workspace/") -> normalized.removePrefix("workspace/")
            normalized.startsWith("/") -> return null
            else -> normalized
        }
        return try {
            val root = workspace.canonicalFile
            val target = if (relative.isEmpty()) root else File(root, relative).canonicalFile
            val rootPath = root.path
            if (target.path == rootPath || target.path.startsWith(rootPath + File.separator)) {
                target
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
