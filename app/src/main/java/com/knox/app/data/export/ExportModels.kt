package com.knox.app.data.export

import kotlinx.serialization.Serializable

/** A binary attachment (currently images) stored on a message as a data URL. */
@Serializable
data class StoredAttachment(
    val type: String = "image",
    val name: String = "",
    val dataUrl: String = "",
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
