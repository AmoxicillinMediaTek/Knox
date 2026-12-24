package com.knox.app.workspace

import android.content.ContentResolver
import android.util.Log
import com.knox.app.data.export.StoredAttachment
import com.knox.app.util.FileTypes
import com.knox.app.util.PendingAttachment
import com.knox.app.util.SniffKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** One saved file: the stored attachment and the reason when it failed. */
data class SavedUpload(
    val attachment: StoredAttachment,
    val reason: String? = null,
)

/**
 * Saves the files the user attached into the `Uploads/` folder of the chat's
 * workspace.
 *
 * The folder is the one the tools use, so the model reads the file with the
 * normal file tools and the IDE shows it next to the other files. A file is
 * never overwritten: an existing file with the same name, size and hash is
 * reused, and a taken name gets a " (1)" suffix.
 */
class UploadStore(
    private val resolver: ContentResolver,
) {

    /** The folder inside the workspace that holds the uploads. */
    val folderName = "Uploads"

    /**
     * Copies every file of a message into the workspace of the chat.
     *
     * The returned list has one entry per picked file, in the same order, with
     * the final path and the state "ok" or "failed".
     */
    suspend fun saveAll(
        chatId: Long,
        pending: List<PendingAttachment>,
    ): List<SavedUpload> = withContext(Dispatchers.IO) {
        if (pending.isEmpty()) return@withContext emptyList()
        val root = WorkspaceFiles.rootOf(WorkspaceRef.ChatWorkspace(chatId))
        if (root == null) {
            Log.w(TAG, "The workspace of the chat $chatId is missing")
            return@withContext pending.map {
                SavedUpload(it.failed(), "The workspace of the chat is missing.")
            }
        }
        val uploads = File(root, folderName)
        if (!uploads.exists() && !uploads.mkdirs()) {
            return@withContext pending.map {
                SavedUpload(it.failed(), "The uploads folder could not be created.")
            }
        }
        excludeFromGit(root)
        pending.map { saveOne(uploads, it) }
    }

    /** Copies one file and returns its stored attachment. */
    private suspend fun saveOne(uploads: File, item: PendingAttachment): SavedUpload {
        val name = item.name
        val temp = File(uploads, ".${name}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            temp.delete()
            openStream(item)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(COPY_CHUNK)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        copied += read
                        if (copied > MAX_FILE_BYTES) {
                            throw UploadException("The file is bigger than 100 MB.")
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            } ?: throw UploadException("The file could not be read.")
            val hash = digest.digest().toHex()

            // A file with the same name, size and hash is the same file: reuse
            // it instead of writing a second copy.
            val direct = File(uploads, name)
            if (direct.isFile && direct.length() == copied && hashOf(direct) == hash) {
                temp.delete()
                return SavedUpload(item.ok("$folderName/$name", copied, kindOf(direct)))
            }

            var target = direct
            var suffix = 1
            while (target.exists()) {
                target = File(uploads, withSuffix(name, suffix++))
            }
            if (!move(temp, target)) {
                // The name was taken in the meantime: try the next one.
                var moved = false
                while (!moved && suffix < MAX_SUFFIXES) {
                    target = File(uploads, withSuffix(name, suffix++))
                    moved = move(temp, target)
                }
                if (!moved) throw UploadException("The file could not be saved.")
            }
            return SavedUpload(item.ok("$folderName/${target.name}", copied, kindOf(target)))
        } catch (ce: CancellationException) {
            temp.delete()
            throw ce
        } catch (t: Throwable) {
            temp.delete()
            val reason = t.message?.takeIf { it.isNotBlank() } ?: "The file could not be saved."
            Log.w(TAG, "Could not save ${item.name}: ${t.message}")
            return SavedUpload(item.failed(), reason)
        }
    }

    /** Opens the content of a picked file. */
    private fun openStream(item: PendingAttachment): InputStream? = try {
        resolver.openInputStream(item.uri)
    } catch (_: Throwable) {
        null
    }

    /**
     * Moves the temp file into place. The move never replaces an existing
     * file: when the name was taken in the meantime the next suffix is used.
     */
    private fun move(temp: File, target: File): Boolean {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return true
        } catch (_: AtomicMoveNotSupportedException) {
            // Fall through to the plain move.
        } catch (_: FileAlreadyExistsException) {
            return false
        } catch (t: Throwable) {
            Log.w(TAG, "The atomic move failed: ${t.message}")
        }
        try {
            Files.move(temp.toPath(), target.toPath())
            return true
        } catch (_: FileAlreadyExistsException) {
            return false
        } catch (t: Throwable) {
            Log.w(TAG, "The move failed: ${t.message}")
            return false
        }
    }

    /** "name.csv" becomes "name (1).csv". */
    fun withSuffix(name: String, index: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) {
            "$name ($index)"
        } else {
            name.substring(0, dot) + " ($index)" + name.substring(dot)
        }
    }

    /** The kind of a saved file, decided by the content. */
    private fun kindOf(file: File): String {
        val sniff = runCatching { FileTypes.sniff(file) }.getOrNull()
        return when (sniff?.kind) {
            SniffKind.IMAGE -> "image"
            SniffKind.TEXT -> "text"
            else -> "binary"
        }
    }

    /** The SHA-256 of a file. */
    private fun hashOf(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_CHUNK)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().toHex()
    } catch (_: Throwable) {
        null
    }

    /**
     * Keeps the uploads out of the git history of the workspace. The file is
     * created when it is missing and the entry is only added once.
     */
    fun excludeFromGit(root: File) {
        runCatching {
            val git = File(root, ".git")
            if (!git.isDirectory) return@runCatching
            val exclude = File(git, "info/exclude")
            exclude.parentFile?.mkdirs()
            val current = if (exclude.isFile) exclude.readText() else ""
            if (current.lines().any { it.trim() == "$folderName/" }) return@runCatching
            val next = if (current.isEmpty()) "$folderName/\n" else current.trimEnd() + "\n$folderName/\n"
            exclude.writeText(next)
        }
    }

    /** The bytes of a hash as a hex string. */
    private fun ByteArray.toHex(): String {
        val builder = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            builder.append(HEX[value shr 4]).append(HEX[value and 0x0F])
        }
        return builder.toString()
    }

    private companion object {
        const val TAG = "UploadStore"
        const val COPY_CHUNK = 64 * 1024
        const val MAX_FILE_BYTES = 100L * 1024 * 1024
        const val MAX_SUFFIXES = 1000
        val HEX = "0123456789abcdef".toCharArray()
    }
}

/** A file that could not be saved. */
class UploadException(message: String) : Exception(message)

/** The stored attachment of a file that was saved. */
private fun PendingAttachment.ok(path: String, size: Long, kind: String): StoredAttachment =
    StoredAttachment(
        name = name,
        path = path,
        size = size,
        mime = mime,
        kind = kind,
        state = "ok",
    )

/** The stored attachment of a file that could not be saved. */
private fun PendingAttachment.failed(): StoredAttachment =
    StoredAttachment(
        name = name,
        path = "",
        size = size,
        mime = mime,
        kind = "binary",
        state = "failed",
    )
