package com.knox.app.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

enum class AttachmentKind { TEXT, IMAGE }

data class PendingAttachment(
    val id: Long,
    val name: String,
    val kind: AttachmentKind,
    val textContent: String? = null,
    val dataUrl: String? = null,
)

sealed interface AttachmentResult {
    data class Ok(val attachment: PendingAttachment) : AttachmentResult
    data object Unsupported : AttachmentResult
    data object Failed : AttachmentResult
}

/** Reads picked files, inlining text and base64-encoding images. */
object AttachmentLoader {

    private val textExtensions = setOf(
        "txt", "md", "markdown", "json", "csv", "kt", "kts", "java", "py", "js", "ts", "tsx",
        "jsx", "xml", "yaml", "yml", "html", "htm", "css", "c", "cc", "cpp", "h", "hpp", "rs",
        "go", "rb", "sh", "bash", "gradle", "toml", "ini", "properties", "log", "sql", "swift", "php",
    )

    private const val MAX_TEXT_BYTES = 300_000
    private const val MAX_IMAGE_BYTES = 6_000_000

    suspend fun load(context: Context, uri: Uri, id: Long): AttachmentResult = withContext(Dispatchers.IO) {
        try {
            val name = displayName(context, uri)
            val mime = context.contentResolver.getType(uri).orEmpty()
            val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
            when {
                mime.startsWith("image/") -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext AttachmentResult.Failed
                    if (bytes.size > MAX_IMAGE_BYTES) return@withContext AttachmentResult.Failed
                    val type = mime.ifBlank { "image/png" }
                    val dataUrl = "data:$type;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
                    AttachmentResult.Ok(PendingAttachment(id, name, AttachmentKind.IMAGE, dataUrl = dataUrl))
                }

                mime.startsWith("text/") ||
                    mime == "application/json" ||
                    mime == "application/xml" ||
                    mime == "application/javascript" ||
                    extension in textExtensions -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext AttachmentResult.Failed
                    if (bytes.size > MAX_TEXT_BYTES) return@withContext AttachmentResult.Failed
                    val text = String(bytes, Charsets.UTF_8)
                    AttachmentResult.Ok(PendingAttachment(id, name, AttachmentKind.TEXT, textContent = text))
                }

                else -> AttachmentResult.Unsupported
            }
        } catch (t: Throwable) {
            AttachmentResult.Failed
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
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
}