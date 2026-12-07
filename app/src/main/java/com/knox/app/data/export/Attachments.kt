package com.knox.app.data.export

import com.knox.app.data.db.MessageEntity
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
fun MessageEntity.attachments(): List<StoredAttachment> =
    attachmentsJson
        ?.takeIf { it.isNotBlank() }
        ?.let { raw -> runCatching { KnoxJson.decodeFromString<List<StoredAttachment>>(raw) }.getOrNull() }
        ?: emptyList()

/** Encode attachments for storage, returning null when there are none. */
fun encodeAttachments(items: List<StoredAttachment>): String? =
    if (items.isEmpty()) null else KnoxJson.encodeToString(items)