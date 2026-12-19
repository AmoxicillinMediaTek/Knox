package com.knox.app.ide

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private enum class FileGlyphKind { TEXT, LINES, IMAGE, ARCHIVE, AUDIO, VIDEO, PLAIN, FOLDER }

private data class FileGlyph(
    val kind: FileGlyphKind,
    val label: String = "",
    val color: Color = Color(0xFF9CA3AF),
)

private enum class FolderGlyph { NONE, SRC, TEST, BUILD, RES, NODE, GITHUB, GRADLE, DOCS, LIB, APP }

private fun folderGlyphFor(name: String): FolderGlyph = when (name.lowercase()) {
    "src" -> FolderGlyph.SRC
    "test", "tests" -> FolderGlyph.TEST
    "build", "dist", "out" -> FolderGlyph.BUILD
    "res", "assets" -> FolderGlyph.RES
    "node_modules" -> FolderGlyph.NODE
    ".github" -> FolderGlyph.GITHUB
    "gradle" -> FolderGlyph.GRADLE
    "docs" -> FolderGlyph.DOCS
    "lib" -> FolderGlyph.LIB
    "app" -> FolderGlyph.APP
    else -> FolderGlyph.NONE
}

/** Plain function of the name: no state is read during composition. */
private fun fileGlyphFor(name: String): FileGlyph {
    val lower = name.lowercase()
    // Exact names that must win over their extension.
    when (lower) {
        "dockerfile", "dockerfile.dev", "containerfile" -> return FileGlyph(FileGlyphKind.TEXT, "DK", Color(0xFF2496ED))
        "makefile", "gnumakefile" -> return FileGlyph(FileGlyphKind.TEXT, "MK", Color(0xFF6B8E23))
        ".gitignore", ".gitattributes", ".gitmodules" -> return FileGlyph(FileGlyphKind.TEXT, "GIT", Color(0xFFF1502F))
    }
    if (lower == "license" || lower.startsWith("license.") || lower == "licence" ||
        lower.startsWith("licence.") || lower == "copying"
    ) {
        return FileGlyph(FileGlyphKind.TEXT, "LIC", Color(0xFF9CA3AF))
    }
    if (lower == "package-lock.json" || lower == "yarn.lock" || lower == "pnpm-lock.yaml" ||
        lower == "cargo.lock" || lower == "poetry.lock" || lower == "gemfile.lock" || lower.endsWith(".lock")
    ) {
        return FileGlyph(FileGlyphKind.TEXT, "LCK", Color(0xFF9CA3AF))
    }
    if (lower.endsWith(".gradle.kts")) {
        return FileGlyph(FileGlyphKind.TEXT, "GR", Color(0xFF5FB4A2))
    }
    val ext = lower.substringAfterLast('.', "")
    return when (ext) {
        "kt", "kts" -> FileGlyph(FileGlyphKind.TEXT, "KT", Color(0xFFA97BFF))
        "java" -> FileGlyph(FileGlyphKind.TEXT, "JV", Color(0xFFF89820))
        "py", "pyw" -> FileGlyph(FileGlyphKind.TEXT, "PY", Color(0xFF3776AB))
        "js", "mjs", "cjs" -> FileGlyph(FileGlyphKind.TEXT, "JS", Color(0xFFF7DF1E))
        "ts" -> FileGlyph(FileGlyphKind.TEXT, "TS", Color(0xFF3178C6))
        "tsx" -> FileGlyph(FileGlyphKind.TEXT, "TX", Color(0xFF61DAFB))
        "jsx" -> FileGlyph(FileGlyphKind.TEXT, "JX", Color(0xFF61DAFB))
        "json" -> FileGlyph(FileGlyphKind.TEXT, "{}", Color(0xFFCBCB41))
        "html", "htm" -> FileGlyph(FileGlyphKind.TEXT, "<>", Color(0xFFE34F26))
        "css", "scss" -> FileGlyph(FileGlyphKind.TEXT, "#", Color(0xFF1572B6))
        "xml", "xsd", "xsl", "plist" -> FileGlyph(FileGlyphKind.TEXT, "XML", Color(0xFFE37933))
        "yaml", "yml" -> FileGlyph(FileGlyphKind.TEXT, "YML", Color(0xFFCB171E))
        "toml" -> FileGlyph(FileGlyphKind.TEXT, "TML", Color(0xFF9C4221))
        "sh", "bash", "zsh" -> FileGlyph(FileGlyphKind.TEXT, "SH", Color(0xFF4EAA25))
        "gradle" -> FileGlyph(FileGlyphKind.TEXT, "GR", Color(0xFF5FB4A2))
        "c" -> FileGlyph(FileGlyphKind.TEXT, "C", Color(0xFF5C8DBC))
        "cc", "cpp", "cxx", "hpp" -> FileGlyph(FileGlyphKind.TEXT, "C++", Color(0xFF659AD2))
        "h" -> FileGlyph(FileGlyphKind.TEXT, "H", Color(0xFFA074C4))
        "go" -> FileGlyph(FileGlyphKind.TEXT, "GO", Color(0xFF00ADD8))
        "rs" -> FileGlyph(FileGlyphKind.TEXT, "RS", Color(0xFFDEA584))
        "swift" -> FileGlyph(FileGlyphKind.TEXT, "SW", Color(0xFFF05138))
        "php" -> FileGlyph(FileGlyphKind.TEXT, "PHP", Color(0xFF777BB4))
        "rb" -> FileGlyph(FileGlyphKind.TEXT, "RB", Color(0xFFCC342D))
        "sql" -> FileGlyph(FileGlyphKind.TEXT, "SQL", Color(0xFFE38C00))
        "lua" -> FileGlyph(FileGlyphKind.TEXT, "LUA", Color(0xFF51A0CF))
        "properties", "ini", "conf", "env" -> FileGlyph(FileGlyphKind.TEXT, "CFG", Color(0xFF9CA3AF))
        "md", "markdown", "txt" -> FileGlyph(FileGlyphKind.LINES, "", Color(0xFF34D399))
        "png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "ico" ->
            FileGlyph(FileGlyphKind.IMAGE, "", Color(0xFFA78BFA))
        "zip", "tar", "gz", "tgz", "7z", "rar", "xz", "bz2" ->
            FileGlyph(FileGlyphKind.ARCHIVE, "", Color(0xFFF59E0B))
        "pdf" -> FileGlyph(FileGlyphKind.TEXT, "PDF", Color(0xFFEF4444))
        "mp3", "wav", "ogg", "flac", "m4a", "aac", "opus" ->
            FileGlyph(FileGlyphKind.AUDIO, "", Color(0xFFEC4899))
        "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v" ->
            FileGlyph(FileGlyphKind.VIDEO, "", Color(0xFFEC4899))
        "apk", "so", "bin", "class", "jar", "dex", "o", "a" ->
            FileGlyph(FileGlyphKind.TEXT, "BIN", Color(0xFF9CA3AF))
        else -> when (lower) {
            "dockerfile", "makefile" -> FileGlyph(FileGlyphKind.TEXT, "DK", Color(0xFF2496ED))
            "license" -> FileGlyph(FileGlyphKind.TEXT, "LIC", Color(0xFF9CA3AF))
            else -> FileGlyph(FileGlyphKind.PLAIN, "", Color(0xFF9CA3AF))
        }
    }
}

/**
 * One drawn document glyph per format, used everywhere in the IDE and in the
 * chat file cards / info view. No icon assets per type.
 */
@Composable
fun FileIcon(
    name: String,
    isDirectory: Boolean,
    expanded: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val folder = isDirectory
    val folderGlyph = remember(name) { if (folder) folderGlyphFor(name) else FolderGlyph.NONE }
    val glyph = remember(name, folder) { if (folder) null else fileGlyphFor(name) }
    val textPaint = remember(size) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }
    val folderColor = if (folder && name.equals("node_modules", true)) {
        Color(0xFF5B6CFF).copy(alpha = 0.6f)
    } else {
        Color(0xFF5B6CFF)
    }
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = (1.5.dp.toPx()).coerceAtLeast(1.2f)
        if (folder) {
            val path = Path().apply {
                moveTo(w * 0.10f, h * 0.26f)
                lineTo(w * 0.40f, h * 0.26f)
                lineTo(w * 0.50f, h * 0.36f)
                lineTo(w * 0.90f, h * 0.36f)
                lineTo(w * 0.90f, h * 0.84f)
                lineTo(w * 0.10f, h * 0.84f)
                close()
            }
            if (!expanded) {
                drawPath(path, folderColor)
            } else {
                drawPath(path, folderColor, style = Stroke(width = stroke, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            if (folderGlyph != FolderGlyph.NONE) {
                val label = when (folderGlyph) {
                    FolderGlyph.SRC -> "<>"
                    FolderGlyph.TEST -> "T"
                    FolderGlyph.BUILD -> "B"
                    FolderGlyph.RES -> "R"
                    FolderGlyph.NODE -> "N"
                    FolderGlyph.GITHUB -> "G"
                    FolderGlyph.GRADLE -> "GR"
                    FolderGlyph.DOCS -> "D"
                    FolderGlyph.LIB -> "L"
                    FolderGlyph.APP -> "A"
                    FolderGlyph.NONE -> ""
                }
                if (label.isNotEmpty()) {
                    textPaint.color = if (expanded) folderColor.toArgb() else android.graphics.Color.WHITE
                    textPaint.textSize = w * if (label.length > 1) 0.24f else 0.30f
                    val baseline = h * 0.66f - (textPaint.descent() + textPaint.ascent()) / 2f
                    drawContext.canvas.nativeCanvas.drawText(label, w * 0.50f, baseline, textPaint)
                }
            }
            return@Canvas
        }

        val spec = glyph ?: FileGlyph(FileGlyphKind.PLAIN, "", Color(0xFF9CA3AF))
        val accent = spec.color
        val page = Path().apply {
            val left = w * 0.18f
            val top = h * 0.08f
            val right = w * 0.82f
            val bottom = h * 0.92f
            val fold = w * 0.20f
            moveTo(left, top)
            lineTo(right - fold, top)
            lineTo(right, top + fold)
            lineTo(right, bottom)
            lineTo(left, bottom)
            close()
        }
        drawPath(page, accent.copy(alpha = 0.14f))
        drawPath(page, accent, style = Stroke(width = stroke, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        // Fold corner.
        drawLine(
            color = accent,
            start = Offset(w * 0.82f - w * 0.20f, h * 0.08f),
            end = Offset(w * 0.82f - w * 0.20f, h * 0.08f + w * 0.20f),
            strokeWidth = stroke * 0.8f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = accent,
            start = Offset(w * 0.82f - w * 0.20f, h * 0.08f + w * 0.20f),
            end = Offset(w * 0.82f, h * 0.08f + w * 0.20f),
            strokeWidth = stroke * 0.8f,
            cap = StrokeCap.Round,
        )
        val cx = w * 0.50f
        val cy = h * 0.60f
        when (spec.kind) {
            FileGlyphKind.TEXT -> {
                val label = spec.label
                if (label.isNotEmpty()) {
                    textPaint.color = accent.toArgb()
                    textPaint.textSize = w * when {
                        label.length >= 4 -> 0.21f
                        label.length == 3 -> 0.24f
                        label.length == 2 -> 0.27f
                        else -> 0.32f
                    }
                    val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
                    drawContext.canvas.nativeCanvas.drawText(label, cx, baseline, textPaint)
                }
            }

            FileGlyphKind.LINES -> {
                val left = w * 0.30f
                val right = w * 0.70f
                for (i in 0..2) {
                    val y = h * (0.42f + i * 0.15f)
                    drawLine(
                        color = accent,
                        start = Offset(left, y),
                        end = Offset(if (i == 2) right - w * 0.12f else right, y),
                        strokeWidth = (w * 0.06f).coerceAtLeast(1.2f),
                        cap = StrokeCap.Round,
                    )
                }
            }

            FileGlyphKind.IMAGE -> {
                drawCircle(accent, radius = w * 0.07f, center = Offset(w * 0.38f, h * 0.50f))
                val mountains = Path().apply {
                    moveTo(w * 0.27f, h * 0.74f)
                    lineTo(w * 0.43f, h * 0.56f)
                    lineTo(w * 0.53f, h * 0.67f)
                    lineTo(w * 0.62f, h * 0.58f)
                    lineTo(w * 0.73f, h * 0.74f)
                    close()
                }
                drawPath(mountains, accent)
            }

            FileGlyphKind.ARCHIVE -> {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.30f, h * 0.42f),
                    size = Size(w * 0.40f, h * 0.32f),
                    cornerRadius = CornerRadius(w * 0.05f),
                    style = Stroke(width = stroke),
                )
                drawLine(accent, Offset(w * 0.30f, h * 0.54f), Offset(w * 0.70f, h * 0.54f), strokeWidth = stroke)
                drawLine(accent, Offset(w * 0.50f, h * 0.42f), Offset(w * 0.50f, h * 0.54f), strokeWidth = stroke)
            }

            FileGlyphKind.AUDIO -> {
                drawCircle(accent, radius = w * 0.085f, center = Offset(w * 0.40f, h * 0.70f))
                drawLine(accent, Offset(w * 0.47f, h * 0.70f), Offset(w * 0.47f, h * 0.42f), strokeWidth = stroke * 1.4f)
                drawLine(accent, Offset(w * 0.47f, h * 0.42f), Offset(w * 0.66f, h * 0.38f), strokeWidth = stroke * 1.4f)
                drawLine(accent, Offset(w * 0.66f, h * 0.38f), Offset(w * 0.66f, h * 0.62f), strokeWidth = stroke * 1.4f)
            }

            FileGlyphKind.VIDEO -> {
                val play = Path().apply {
                    moveTo(w * 0.38f, h * 0.40f)
                    lineTo(w * 0.68f, h * 0.57f)
                    lineTo(w * 0.38f, h * 0.74f)
                    close()
                }
                drawPath(play, accent)
            }

            FileGlyphKind.PLAIN -> Unit
            FileGlyphKind.FOLDER -> Unit
        }
    }
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255f).toInt(),
    (red * 255f).toInt(),
    (green * 255f).toInt(),
    (blue * 255f).toInt(),
)
