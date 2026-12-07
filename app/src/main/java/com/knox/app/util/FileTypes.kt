package com.knox.app.util

/** File classification used by file cards and the file preview. */
enum class FileKind { CODE, TEXT, IMAGE, ARCHIVE, GENERIC }

object FileTypes {

    private val codeExtensions = setOf(
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "cc", "cpp", "h", "hpp",
        "rs", "go", "rb", "php", "swift", "sh", "bash", "sql", "gradle", "toml", "ini",
        "yaml", "yml", "xml", "json", "html", "htm", "css", "scss",
    )

    private val textExtensions = setOf("txt", "md", "markdown", "log", "csv", "properties", "conf", "cfg")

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
}
