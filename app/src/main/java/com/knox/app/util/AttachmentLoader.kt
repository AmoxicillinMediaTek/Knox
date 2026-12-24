package com.knox.app.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * A file the user picked. It is not read yet: the content is copied into the
 * workspace of the chat when the message is sent.
 */
data class PendingAttachment(
    val id: Long,
    /** The sanitized display name of the file. */
    val name: String,
    /** Where the content comes from. */
    val uri: Uri,
    /** The size of the source file, 0 when the provider does not know it. */
    val size: Long,
    /** The MIME type of the source file. */
    val mime: String,
)

sealed interface AttachmentResult {
    data class Ok(val attachment: PendingAttachment) : AttachmentResult

    /** The file was refused; the message is shown above the chips. */
    data class Rejected(val message: String) : AttachmentResult

    data object Failed : AttachmentResult
}

/**
 * Reads the metadata of picked files. The content itself is never loaded
 * here: it is streamed into the workspace when the message is sent.
 */
object AttachmentLoader {

    /** The biggest file the app accepts. */
    const val MAX_FILE_BYTES = 100L * 1024 * 1024

    /** The most files in one message. */
    const val MAX_FILES = 20

    /** The free space a file needs on top of its own size. */
    const val STORAGE_HEADROOM = 256L * 1024 * 1024

    /** The longest file name that is stored. */
    const val MAX_NAME_LENGTH = 120

    suspend fun load(context: Context, uri: Uri, id: Long): AttachmentResult =
        withContext(Dispatchers.IO) {
            try {
                val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
                val rawName = displayName(context, uri)
                val name = sanitizeName(rawName, mime)
                val size = sizeOf(context, uri)
                if (size > 0 && size > MAX_FILE_BYTES) {
                    return@withContext AttachmentResult.Rejected(
                        "\"$name\" is bigger than 100 MB.",
                    )
                }
                val free = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
                if (free > 0 && size > 0 && free < size + STORAGE_HEADROOM) {
                    return@withContext AttachmentResult.Rejected(
                        "There is not enough free space for \"$name\".",
                    )
                }
                AttachmentResult.Ok(PendingAttachment(id, name, uri, size, mime))
            } catch (_: Throwable) {
                AttachmentResult.Failed
            }
        }

    /** The display name of the file, or the last segment of the path. */
    private fun displayName(context: Context, uri: Uri): String {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) {
                    name = cursor.getString(index) ?: name
                }
            }
        }
        return name
    }

    /** The size of the file, 0 when the provider does not know it. */
    private fun sizeOf(context: Context, uri: Uri): Long {
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                    size = cursor.getLong(index)
                }
            }
        }
        return size.coerceAtLeast(0L)
    }

    /**
     * A safe file name: only the last path segment, without control
     * characters, at most [MAX_NAME_LENGTH] characters and never "." or "..".
     */
    fun sanitizeName(raw: String, mime: String): String {
        var name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        name = name.filter { ch -> ch.code >= 32 && ch.code != 127 }
        if (name.isEmpty() || name == "." || name == "..") {
            name = "file" + extensionForMime(mime)
        }
        if (name.length > MAX_NAME_LENGTH) {
            val extension = name.substringAfterLast('.', "")
            val stem = if (extension.isNotEmpty() && extension.length < 16) {
                name.dropLast(extension.length + 1)
            } else {
                name
            }
            val keep = (MAX_NAME_LENGTH - extension.length - 1).coerceAtLeast(1)
            name = stem.take(keep) + if (extension.isNotEmpty()) ".$extension" else ""
        }
        return name
    }

    /** The extension of a MIME type, with the dot. */
    private fun extensionForMime(mime: String): String = when {
        mime.startsWith("image/") -> ".${mime.removePrefix("image/").substringBefore('+')}"
        mime.startsWith("text/") -> ".${mime.removePrefix("text/").substringBefore('+')}"
        mime == "application/pdf" -> ".pdf"
        mime == "application/json" -> ".json"
        mime == "application/zip" -> ".zip"
        else -> ""
    }.lowercase(Locale.US)
}
