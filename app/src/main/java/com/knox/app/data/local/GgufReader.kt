package com.knox.app.data.local

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/** Reads GGUF v2/v3 metadata only; tensor data is never opened. */
object GgufReader {
    data class Metadata(
        val architecture: String,
        val name: String,
        val sizeLabel: String,
        val trainContext: Long,
        val blockCount: Long,
        val embeddingLength: Long,
        val headCount: Long,
        val headCountKv: Long,
        val chatTemplate: String,
    ) {
        val hasChatTemplate: Boolean get() = chatTemplate.isNotBlank()
    }

    fun read(file: File): Metadata = file.inputStream().buffered().use(::read)

    fun read(input: InputStream): Metadata {
        val reader = Reader(BufferedInputStream(input))
        val magic = reader.bytes(4)
        require(magic.contentEquals(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))) {
            "Not a valid GGUF file"
        }
        val version = reader.u32()
        require(version == 2L || version == 3L) { "Unsupported GGUF version $version" }
        reader.u64() // tensor count
        val keyCount = reader.u64()
        require(keyCount in 0..MAX_KEYS) { "Invalid GGUF metadata count" }
        val values = HashMap<String, Any>(32)
        repeat(keyCount.toInt()) {
            val key = reader.string()
            val type = reader.u32().toInt()
            val keep = key == "general.architecture" || key == "general.name" ||
                key == "general.size_label" || key == "tokenizer.chat_template" ||
                key.endsWith(".context_length") || key.endsWith(".block_count") ||
                key.endsWith(".embedding_length") || key.endsWith(".attention.head_count") ||
                key.endsWith(".attention.head_count_kv")
            reader.value(type, keep)?.let { values[key] = it }
        }
        val architecture = values["general.architecture"] as? String ?: ""
        fun number(suffix: String): Long =
            (values[if (architecture.isBlank()) suffix else "$architecture.$suffix"] as? Number)?.toLong() ?: 0L

        return Metadata(
            architecture = architecture,
            name = values["general.name"] as? String ?: "",
            sizeLabel = values["general.size_label"] as? String ?: "",
            trainContext = number("context_length"),
            blockCount = number("block_count"),
            embeddingLength = number("embedding_length"),
            headCount = number("attention.head_count"),
            headCountKv = number("attention.head_count_kv"),
            chatTemplate = (values["tokenizer.chat_template"] as? String).orEmpty(),
        )
    }

    private class Reader(private val input: BufferedInputStream) {
        private var consumed = 0L

        fun bytes(count: Int): ByteArray {
            require(count >= 0)
            account(count.toLong())
            val result = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(result, offset, count - offset)
                if (read < 0) throw IllegalArgumentException("Truncated GGUF header")
                offset += read
            }
            return result
        }

        fun u32(): Long = readLong(4, signed = false)
        fun u64(): Long = readLong(8, signed = false)

        private fun readLong(size: Int, signed: Boolean): Long {
            val b = bytes(size)
            val buffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            return if (size == 4) buffer.int.toLong() and 0xffffffffL else {
                val value = buffer.long
                if (!signed && value < 0) throw IllegalArgumentException("GGUF integer too large")
                value
            }
        }

        fun string(): String {
            val length = u64()
            require(length <= MAX_STRING_BYTES && length <= remainingHeader()) { "GGUF string is too large" }
            return bytes(length.toInt()).toString(Charset.forName("UTF-8"))
        }

        fun value(type: Int, keep: Boolean): Any? = when (type) {
            0 -> scalar(1, keep) { it[0].toInt() and 0xff }
            1 -> scalar(1, keep) { it[0].toInt() }
            2 -> scalar(2, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff }
            3 -> scalar(2, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).short.toInt() }
            4 -> scalar(4, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL }
            5 -> scalar(4, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).int }
            6 -> scalar(4, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).float }
            7 -> scalar(1, keep) { it[0].toInt() != 0 }
            8 -> if (keep) string() else { skipString(); null }
            9 -> readArray(keep)
            10 -> scalar(8, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).long }
            11 -> scalar(8, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).long }
            12 -> scalar(8, keep) { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).double }
            else -> throw IllegalArgumentException("Unsupported GGUF metadata type $type")
        }

        private fun <T> scalar(size: Int, keep: Boolean, decode: (ByteArray) -> T): T? {
            val data = bytes(size)
            return if (keep) decode(data) else null
        }

        private fun skipString() {
            val length = u64()
            require(length <= MAX_HEADER_BYTES && length <= remainingHeader()) { "GGUF string is too large" }
            skipFully(length)
        }

        private fun skipFully(length: Long) {
            var remaining = length
            while (remaining > 0L) {
                val skipped = input.skip(remaining.coerceAtMost(64 * 1024L))
                if (skipped > 0L) {
                    account(skipped)
                    remaining -= skipped
                } else {
                    if (input.read() < 0) throw IllegalArgumentException("Truncated GGUF header")
                    account(1)
                    remaining--
                }
            }
        }

        private fun readArray(keep: Boolean): Any? {
            val elementType = u32().toInt()
            val count = u64()
            require(count <= MAX_ARRAY_ITEMS) { "GGUF array is too large" }
            if (keep && elementType == 8) {
                val strings = ArrayList<String>(minOf(count.toInt(), 1024))
                repeat(count.toInt()) {
                    if (strings.sumOf { it.length.toLong() } < MAX_STRING_BYTES) strings.add(string()) else skipString()
                }
                return strings.joinToString("\n")
            }
            repeat(count.toInt()) { value(elementType, keep = false) }
            return null
        }

        private fun remainingHeader() = MAX_HEADER_BYTES - consumed
        private fun account(count: Long) {
            consumed += count
            require(consumed <= MAX_HEADER_BYTES) { "GGUF header exceeds limit" }
        }

    }

    private const val MAX_HEADER_BYTES = 256L * 1024 * 1024
    private const val MAX_STRING_BYTES = 1024L * 1024
    private const val MAX_KEYS = 1_000_000L
    private const val MAX_ARRAY_ITEMS = 1_000_000L
}

object InstructDetector {
    data class Result(val isInstruct: Boolean, val reason: String)

    fun detect(name: String, fileName: String = "", hasChatTemplate: Boolean? = null): Result {
        val tokens = tokenize("$name $fileName")
        val instruct = tokens.any { it in INSTRUCT }
        val base = tokens.any { it in BASE }
        return when {
            hasChatTemplate == false -> Result(false, "This model has no chat template")
            base && !instruct -> Result(false, "This model appears to be a base model")
            else -> Result(true, "Instruction-tuned model")
        }
    }

    private fun tokenize(value: String): Set<String> =
        value.lowercase().split(Regex("[-_.:/\\s]+")).filter { it.isNotBlank() }.toSet()

    private val INSTRUCT = setOf("instruct", "inst", "chat", "it", "sft", "dpo", "rlhf", "assistant")
    private val BASE = setOf("base", "pt", "pretrained", "foundation", "completion")
}

fun quantizationFromFileName(fileName: String): String =
    Regex("(?i)(IQ[1-4]_[A-Z0-9_]+|Q[2-8]_[A-Z0-9_]+|F16|F32|BF16|FP16|FP32)")
        .find(fileName)?.value?.uppercase() ?: "GGUF"
