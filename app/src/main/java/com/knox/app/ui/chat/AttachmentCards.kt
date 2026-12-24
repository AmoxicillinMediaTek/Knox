package com.knox.app.ui.chat

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.export.StoredAttachment
import com.knox.app.ide.FileIcon
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.humanFileSize
import com.knox.app.workspace.WorkspaceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** A small cache of the thumbnails of the attached images. */
private val thumbnailCache = object : LruCache<String, ImageBitmap>(16) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = 1
}

/**
 * The card of one file the user attached. It shows the name and the size of
 * the saved file; a file that is gone is dimmed.
 */
@Composable
fun AttachmentCard(
    chatId: Long,
    attachment: StoredAttachment,
    onOpen: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(14.dp)
    var missing by remember(attachment.path) { mutableStateOf(false) }

    LaunchedEffect(chatId, attachment.path) {
        if (attachment.path.isBlank() || attachment.state != "ok") return@LaunchedEffect
        // A negative answer is never cached for long: the file may appear
        // again while the card is on the screen.
        while (true) {
            val exists = withContext(Dispatchers.IO) { fileOf(chatId, attachment.path) != null }
            missing = !exists
            if (exists) return@LaunchedEffect
            delay(2_000L)
        }
    }

    val isImage = attachment.kind == "image"
    Row(
        Modifier
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.border, shape)
            .clickable { onOpen() }
            .padding(10.dp)
            .alpha(if (missing) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isImage) {
            AttachmentThumbnail(chatId, attachment.path, attachment.name)
        } else {
            FileIcon(name = attachment.name, isDirectory = false, expanded = false, size = 24.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            KText(
                middleEllipsis(attachment.name, 40),
                color = colors.textPrimary,
                style = KnoxTheme.typography.body.copy(
                    fontSize = scaledSp(14f),
                    fontWeight = FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val subtitle = when {
                attachment.state == "failed" -> "Couldn't save"
                attachment.state == "saving" -> "Saving..."
                missing -> "File not found"
                attachment.size > 0L -> humanFileSize(attachment.size)
                else -> ""
            }
            KText(
                subtitle,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (attachment.state) {
            "saving" -> KnoxSpinner(size = 14.dp, color = colors.textSecondary)
            "failed" -> KnoxIcon(
                Icons.Outlined.Close,
                "Couldn't save",
                Modifier.size(16.dp),
                colors.danger,
            )
        }
    }
}

/** The thumbnail of an attached image, decoded off the main thread. */
@Composable
private fun AttachmentThumbnail(chatId: Long, path: String, name: String) {
    val colors = KnoxTheme.colors
    var image by remember(chatId, path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(chatId, path) {
        if (path.isBlank()) return@LaunchedEffect
        image = withContext(Dispatchers.IO) {
            fileOf(chatId, path)?.let { decodeThumbnail(it) }
        }
    }
    Box(
        Modifier
            .size(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.settingsCard),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** The file of an attachment, or null when it is gone. */
private suspend fun fileOf(chatId: Long, path: String): File? {
    if (path.isBlank()) return null
    val file = runCatching { WorkspaceFiles.resolve(chatId, path) }.getOrNull() ?: return null
    return if (file.isFile) file else null
}

/** Decodes a small thumbnail of an image. */
private fun decodeThumbnail(file: File): ImageBitmap? = try {
    val key = "${file.absolutePath}:${file.lastModified()}"
    val cached = thumbnailCache.get(key)
    if (cached != null) {
        cached
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (bounds.outWidth / sample > THUMBNAIL_PIXELS ||
                bounds.outHeight / sample > THUMBNAIL_PIXELS
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                ?: return null
            val image = bitmap.asImageBitmap()
            thumbnailCache.put(key, image)
            image
        }
    }
} catch (_: Throwable) {
    null
}

private const val THUMBNAIL_PIXELS = 320
