package com.knox.app.util

import java.io.File

/** Decoded UTF-8 text with the file's BOM and CRLF state. */
data class DecodedText(
    val text: String,
    val bom: Boolean,
    val crlf: Boolean,
)

/**
 * The one atomic text saver shared by the file viewer and the IDE: UTF-8,
 * CRLF and BOM kept, written to a temp file in the same folder and renamed
 * over the target.
 */
object AtomicTextFile {
    fun decode(bytes: ByteArray): DecodedText {
        val bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        val start = if (bom) 3 else 0
        val text = String(bytes, start, bytes.size - start, Charsets.UTF_8)
        return DecodedText(text = text, bom = bom, crlf = text.contains("\r\n"))
    }

    fun encode(text: String, bom: Boolean, crlf: Boolean): ByteArray {
        var value = text.replace("\r\n", "\n").replace('\r', '\n')
        if (crlf) value = value.replace("\n", "\r\n")
        val body = value.toByteArray(Charsets.UTF_8)
        if (!bom) return body
        val withBom = ByteArray(body.size + 3)
        withBom[0] = 0xEF.toByte()
        withBom[1] = 0xBB.toByte()
        withBom[2] = 0xBF.toByte()
        body.copyInto(withBom, destinationOffset = 3)
        return withBom
    }

    fun writeAtomically(file: File, bytes: ByteArray) {
        val parent = file.parentFile ?: error("The file has no parent folder.")
        if (!parent.exists()) parent.mkdirs()
        val temp = File(parent, ".${file.name}.knox-tmp")
        try {
            temp.delete()
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) error("Could not replace the file.")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
