package com.knox.app.data.export

import kotlinx.serialization.Serializable

/**
 * A file the user attached to a message.
 *
 * The file itself is saved in the `Uploads/` folder of the chat's workspace;
 * the message only stores its name and the path of the saved copy, never its
 * content.
 */
@Serializable
data class StoredAttachment(
    /** The name the user sees. */
    val name: String = "",
    /** The path relative to the workspace root, such as "Uploads/report.csv". */
    val path: String = "",
    /** The size of the saved file in bytes. */
    val size: Long = 0L,
    /** The MIME type of the source file. */
    val mime: String = "",
    /** "text", "image" or "binary". */
    val kind: String = "binary",
    /** "saving", "ok" or "failed". */
    val state: String = "ok",
)

@Serializable
data class ExportMessage(
    val role: String,
    val content: String,
    val reasoning: String? = null,
    val thinkingMs: Long? = null,
    val createdAt: Long,
    val attachments: List<StoredAttachment> = emptyList(),
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolArgsJson: String? = null,
    val toolStatus: String? = null,
)

@Serializable
data class ExportChat(
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messages: List<ExportMessage> = emptyList(),
)

@Serializable
data class ExportBundle(
    val app: String = "Knox",
    val version: Int = 1,
    val exportedAt: Long = 0L,
    val chats: List<ExportChat> = emptyList(),
)
