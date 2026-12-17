package com.knox.app.util

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** File classification used by file cards and the file preview. */
enum class FileKind { CODE, TEXT, IMAGE, ARCHIVE, GENERIC }

enum class SniffKind { IMAGE, TEXT, BINARY }

data class SniffResult(
    val kind: SniffKind,
    val mime: String,
)

object FileTypes {
    const val MAX_EDIT_BYTES = 2L * 1024L * 1024L
    const val MAX_TEXT_BYTES = 10L * 1024L * 1024L
    private const val SNIFF_BYTES = 64 * 1024
    private const val BINARY_SCAN_BYTES = 8 * 1024

    private val codeExtensions = setOf(
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "cc", "cpp", "h", "hpp",
        "rs", "go", "rb", "php", "swift", "sh", "bash", "sql", "gradle", "toml", "ini",
        "yaml", "yml", "xml", "json", "html", "htm", "css", "scss",
    )

    private val textExtensions = setOf("txt", "md", "markdown", "log", "csv", "properties", "conf", "cfg", "svg")

    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "svg")

    private val archiveExtensions = setOf("zip", "tar", "gz", "tgz", "xz", "7z", "rar", "bz2")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun kind(name: String): FileKind = when (extension(name)) {
        in codeExtensions -> FileKind.CODE
        in textExtensions -> FileKind.TEXT
        in imageExtensions -> FileKind.IMAGE
        in archiveExtensions -> FileKind.ARCHIVE
        else -> FileKind.GENERIC
    }

    fun isText(name: String): Boolean = kind(name) == FileKind.CODE || kind(name) == FileKind.TEXT

    fun isImage(name: String): Boolean = kind(name) == FileKind.IMAGE

    fun mimeFor(name: String): String = when (extension(name)) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "json" -> "application/json"
        "txt" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js" -> "text/javascript"
        "xml" -> "application/xml"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "gz" -> "application/gzip"
        "tar" -> "application/x-tar"
        else -> "application/octet-stream"
    }

    /** Sniffs a file from its leading bytes on the caller's worker thread. */
    fun sniff(file: File): SniffResult {
        val prefix = try {
            file.inputStream().use { input ->
                val buffer = ByteArray(SNIFF_BYTES)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total == buffer.size) buffer else buffer.copyOf(total)
            }
        } catch (_: Throwable) {
            return SniffResult(SniffKind.BINARY, "application/octet-stream")
        }
        return sniffBytes(prefix, file.name, file.length() >= SNIFF_BYTES)
    }

    fun sniffBytes(bytes: ByteArray, name: String, clipped: Boolean = false): SniffResult {
        imageMime(bytes)?.let { return SniffResult(SniffKind.IMAGE, it) }
        for (i in 0 until minOf(bytes.size, BINARY_SCAN_BYTES)) {
            if (bytes[i] == 0.toByte()) {
                return SniffResult(SniffKind.BINARY, "application/octet-stream")
            }
        }
        val text = decodeUtf8Prefix(bytes, SNIFF_BYTES, clipped)
            ?: return SniffResult(SniffKind.BINARY, "application/octet-stream")
        val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val lower = trimmed.take(1024).lowercase()
        val looksSvg = lower.contains("<svg") || (extension(name) == "svg" && lower.contains("<"))
        if (looksSvg) return SniffResult(SniffKind.TEXT, "image/svg+xml")
        val mime = when {
            extension(name) == "svg" -> "image/svg+xml"
            mimeFor(name) != "application/octet-stream" -> mimeFor(name)
            else -> "text/plain"
        }
        return SniffResult(SniffKind.TEXT, mime)
    }

    fun imageMime(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) return "image/png"
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (bytes.size >= 6) {
            val head = String(bytes, 0, 6, Charsets.ISO_8859_1)
            if (head == "GIF87a" || head == "GIF89a") return "image/gif"
        }
        if (bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" &&
            String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP"
        ) return "image/webp"
        return null
    }

    /**
     * Strict UTF-8 validation of the leading bytes. When the sample was cut
     * from a larger file, an incomplete trailing multibyte sequence is dropped
     * before decoding; a UTF-8 BOM is skipped.
     */
    private fun decodeUtf8Prefix(bytes: ByteArray, limit: Int, clipped: Boolean): String? {
        var start = 0
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) start = 3
        var end = minOf(bytes.size, limit)
        if (clipped && end == limit) {
            // Drop only an incomplete trailing UTF-8 sequence at the cut. A
            // complete multibyte character ending exactly at the limit stays.
            var seqStart = end - 1
            while (seqStart >= start && end - seqStart < 4 &&
                (bytes[seqStart].toInt() and 0xC0) == 0x80
            ) {
                seqStart--
            }
            if (seqStart >= start) {
                if ((bytes[seqStart].toInt() and 0x80) != 0) {
                    val lead = bytes[seqStart].toInt() and 0xFF
                    val expected = when {
                        lead in 0xC2..0xDF -> 2
                        lead in 0xE0..0xEF -> 3
                        lead in 0xF0..0xF4 -> 4
                        else -> 1
                    }
                    if (end - seqStart < expected) end = seqStart
                }
            }
        }
        if (end <= start) return ""
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, start, end - start)).toString()
        } catch (_: Throwable) {
            null
        }
    }
}
