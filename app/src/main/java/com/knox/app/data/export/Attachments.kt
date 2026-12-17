package com.knox.app.data.export

import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.MessageListRow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Shared Json configuration for the whole app. */
val KnoxJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    explicitNulls = false
}

/** Decoded attachments for a stored message. */
fun MessageEntity.attachments(): List<StoredAttachment> = decodeAttachments(attachmentsJson)

/** Decoded attachments for the lightweight chat list row. */
fun MessageListRow.attachments(): List<StoredAttachment> = decodeAttachments(attachmentsJson)

private fun decodeAttachments(raw: String?): List<StoredAttachment> =
    raw
        ?.takeIf { it.isNotBlank() }
        ?.let { value -> runCatching { KnoxJson.decodeFromString<List<StoredAttachment>>(value) }.getOrNull() }
        ?: emptyList()

/** Encode attachments for storage, returning null when there are none. */
fun encodeAttachments(items: List<StoredAttachment>): String? =
    if (items.isEmpty()) null else KnoxJson.encodeToString(items)