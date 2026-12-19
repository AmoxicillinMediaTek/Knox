package com.knox.app.workspace

import com.knox.app.data.db.ChatDao
import com.knox.app.data.db.ProjectDao
import java.io.File

/**
 * The single workspace path resolver. Every tool, file card, viewer, share,
 * save, IDE operation, run launcher and Git command resolves paths through
 * here so `/workspace/...`, relative paths and canonical containment behave
 * the same everywhere. Missing workspace folders are created lazily for an
 * existing chat; negative existence is never cached.
 */
object WorkspaceFiles {
    @Volatile private var manager: WorkspaceManager? = null
    @Volatile private var chatDao: ChatDao? = null
    @Volatile private var projectDao: ProjectDao? = null
    @Volatile private var projectsRoot: File? = null

    fun init(
        workspaceManager: WorkspaceManager,
        dao: ChatDao,
        projects: ProjectDao? = null,
        projectsDirectory: File? = null,
    ) {
        manager = workspaceManager
        chatDao = dao
        projectDao = projects
        projectsRoot = projectsDirectory
    }

    /** Canonical folder for a standalone project, or null when it is gone. */
    fun projectDirectory(dirName: String): File? {
        if (dirName.isBlank()) return null
        val root = projectsRoot ?: return null
        return try {
            val rootCanonical = root.canonicalFile
            val target = File(root, dirName).canonicalFile
            val rootPath = rootCanonical.path
            if (target.path != rootPath && target.path.startsWith(rootPath + File.separator) &&
                target.isDirectory
            ) {
                target
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Root folder for [ref]. A chat with `projectId` set uses that standalone
     * project folder (never its own workspaces entry). Returns null when the
     * chat/project is missing or a project folder was deleted.
     */
    suspend fun rootOf(ref: WorkspaceRef): File? = when (ref) {
        is WorkspaceRef.Standalone -> {
            val project = projectDao?.getById(ref.projectId) ?: return null
            projectDirectory(project.dirName)
        }

        is WorkspaceRef.ChatWorkspace -> {
            if (ref.chatId <= 0L) return null
            val manager = manager ?: return null
            val dao = chatDao ?: return null
            val chat = dao.getById(ref.chatId) ?: return null
            val projectId = chat.projectId
            if (projectId != null) {
                val project = projectDao?.getById(projectId) ?: return null
                projectDirectory(project.dirName)
            } else {
                val dir = manager.ensureWorkspace(chat.id, chat.title, chat.workspaceDirName) ?: return null
                if (chat.workspaceDirName.isBlank()) dao.setWorkspaceDirName(chat.id, dir.name)
                dir
            }
        }
    }

    suspend fun workspaceFor(chatId: Long): File? = rootOf(WorkspaceRef.ChatWorkspace(chatId))

    /** Resolves [rawPath] inside the workspace for [ref], or null when outside/missing. */
    suspend fun resolve(ref: WorkspaceRef, rawPath: String): File? {
        val root = rootOf(ref) ?: return null
        return resolveIn(root, rawPath)
    }

    /** Resolves [rawPath] inside the chat's workspace (legacy entry point). */
    suspend fun resolve(chatId: Long, rawPath: String): File? =
        resolve(WorkspaceRef.ChatWorkspace(chatId), rawPath)

    /** Pure path resolution against an already known workspace folder. */
    fun resolveIn(workspace: File, rawPath: String): File? {
        val path = rawPath.trim()
        if (path.isEmpty() || path.indexOf('\u0000') >= 0) return null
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
