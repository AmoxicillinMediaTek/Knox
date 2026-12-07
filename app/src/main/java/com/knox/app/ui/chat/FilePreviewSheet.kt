package com.knox.app.ui.chat

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.FileTypes
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun FilePreviewSheet(workspace: File, path: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = KnoxTheme.colors
    val scope = rememberCoroutineScope()

    var file by remember(path) { mutableStateOf<File?>(null) }
    var loaded by remember(path) { mutableStateOf(false) }
    var text by remember(path) { mutableStateOf<String?>(null) }
    var bitmap by remember(path) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }

    LaunchedEffect(path) {
        withContext(Dispatchers.IO) {
            val resolved = resolveInWorkspace(workspace, path)
            file = resolved
            if (resolved != null && resolved.isFile) {
                val name = resolved.name
                when {
                    FileTypes.isImage(name) -> bitmap = decodeSampled(resolved)
                    FileTypes.isText(name) -> {
                        text = runCatching {
                            val bytes = resolved.readBytes()
                            String(bytes.copyOf(minOf(bytes.size, 200 * 1024)), Charsets.UTF_8) +
                                if (bytes.size > 200 * 1024) "\n...[truncated at 200 KB]..." else ""
                        }.getOrNull()
                    }
                }
            }
            loaded = true
        }
    }

    val name = file?.name ?: path.substringAfterLast('/')
    val mime = FileTypes.mimeFor(name)

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(mime),
    ) { uri ->
        val source = file
        if (uri != null && source != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        source.inputStream().use { it.copyTo(output) }
                    }
                }.onSuccess { withContext(Dispatchers.Main) { context.toast("Saved") } }
                    .onFailure { withContext(Dispatchers.Main) { context.toast("Could not save file") } }
            }
        }
    }

    KnoxBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            KText(middleEllipsisForTitle(name), style = KnoxTheme.typography.title, maxLines = 2)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                KnoxButton("Share", onClick = { file?.let { shareFile(context, it) } }, filled = false, enabled = file != null)
                Spacer(Modifier.width(8.dp))
                KnoxButton("Save", onClick = { saveLauncher.launch(name) }, filled = false, enabled = file != null)
                if (text != null) {
                    Spacer(Modifier.width(8.dp))
                    KnoxButton(
                        "Copy",
                        onClick = {
                            text?.let {
                                context.copyToClipboard(it)
                                context.toast("Copied")
                            }
                        },
                        filled = false,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                bitmap != null -> Image(
                    bitmap = bitmap!!,
                    contentDescription = name,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit,
                )

                text != null -> Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.codeBackground)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        BasicText(
                            text = text.orEmpty(),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textPrimary),
                        )
                    }
                }

                loaded -> KText(
                    "No preview available",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                )

                else -> KText("Loading...", color = colors.textSecondary, style = KnoxTheme.typography.body)
            }
        }
    }
}

private fun middleEllipsisForTitle(name: String, max: Int = 60): String =
    if (name.length <= max) name else name.take(max / 2) + "…" + name.takeLast(max / 2)

private fun decodeSampled(file: File): androidx.compose.ui.graphics.ImageBitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
    } catch (t: Throwable) {
        null
    }
}

private fun shareFile(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = FileTypes.mimeFor(file.name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "Share file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (t: Throwable) {
        context.toast("Could not share file")
    }
}
