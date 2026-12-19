package com.knox.app.workspace

/**
 * Identifies a workspace folder: either a chat's own workspace under
 * filesDir/workspaces or a standalone IDE project under filesDir/projects.
 * Chat workspaces that are bound to a project resolve to that project folder.
 */
sealed interface WorkspaceRef {
    data class ChatWorkspace(val chatId: Long) : WorkspaceRef
    data class Standalone(val projectId: Long) : WorkspaceRef

    /** Stable key used in routes, DataStore and run configurations. */
    val key: String
        get() = when (this) {
            is ChatWorkspace -> "chat:$chatId"
            is Standalone -> "proj:$projectId"
        }

    companion object {
        fun parse(raw: String?): WorkspaceRef? {
            val value = raw?.trim().orEmpty()
            if (value.startsWith("chat:")) {
                val id = value.removePrefix("chat:").toLongOrNull() ?: return null
                return if (id > 0L) ChatWorkspace(id) else null
            }
            if (value.startsWith("proj:")) {
                val id = value.removePrefix("proj:").toLongOrNull() ?: return null
                return if (id > 0L) Standalone(id) else null
            }
            return null
        }
    }
}
