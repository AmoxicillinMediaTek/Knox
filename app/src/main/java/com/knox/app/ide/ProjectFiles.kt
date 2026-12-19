package com.knox.app.ide

import java.io.File

/** Result of a project file operation: the affected relative path or an error. */
sealed interface PathResult {
    data class Ok(val relativePath: String) : PathResult
    data class Error(val message: String) : PathResult
}

/**
 * One layer for every file operation of the IDE, on top of WorkspaceFiles:
 * canonical containment on every call, symlink escapes rejected, `.git` off
 * limits, no overwrites without an explicit confirmation, root undeletable.
 */
object ProjectFiles {
    private const val MAX_SEGMENT_BYTES = 255

    fun sanitizeName(name: String): String {
        val cleaned = buildString {
            for (ch in name.trim()) {
                append(
                    if (ch.isLetterOrDigit() || ch == ' ' || ch == '.' || ch == '-' || ch == '_') ch
                    else '_',
                )
            }
        }.trim('.', ' ').take(40)
        return cleaned.ifBlank { "project" }
    }

    fun isInsideRoot(root: File, target: File): Boolean = try {
        val rootCanonical = root.canonicalFile
        val targetCanonical = target.canonicalFile
        targetCanonical.path == rootCanonical.path ||
            targetCanonical.path.startsWith(rootCanonical.path + File.separator)
    } catch (_: Throwable) {
        false
    }

    fun hasGitSegment(relative: String): Boolean =
        relative.replace('\\', '/').split('/').any { it == ".git" }

    /** Resolves a user-typed relative path inside [root], rejecting unsafe segments. */
    fun normalizeRelative(root: File, raw: String, allowEmpty: Boolean = false): String? {
        val cleaned = raw.trim().replace('\\', '/')
        if (cleaned.isEmpty()) return if (allowEmpty) "" else null
        if (cleaned.indexOf('\u0000') >= 0) return null
        if (cleaned.startsWith("/")) return null
        val segments = cleaned.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return if (allowEmpty) "" else null
        for (segment in segments) {
            if (segment == "." || segment == ".." || segment == ".git") return null
            if (segment.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES) return null
        }
        val normalized = segments.joinToString("/")
        val target = File(root, normalized)
        if (!isInsideRoot(root, target)) return null
        return normalized
    }

    fun resolve(root: File, relative: String): File? {
        val normalized = normalizeRelative(root, relative, allowEmpty = true) ?: return null
        return try {
            val rootCanonical = root.canonicalFile
            val target = if (normalized.isEmpty()) rootCanonical else File(rootCanonical, normalized).canonicalFile
            if (target.path == rootCanonical.path || target.path.startsWith(rootCanonical.path + File.separator)) {
                target
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun exists(root: File, relative: String): Boolean = resolve(root, relative)?.exists() == true

    fun createFile(root: File, relative: String, content: String = ""): PathResult {
        val normalized = normalizeRelative(root, relative)
            ?: return PathResult.Error("Invalid name")
        val target = resolve(root, normalized) ?: return PathResult.Error("Invalid path")
        if (target.exists()) return PathResult.Error("A file or folder with that name already exists")
        return try {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            if (!parent!!.exists()) return PathResult.Error("Could not create the folder")
            target.writeText(content, Charsets.UTF_8)
            PathResult.Ok(normalized)
        } catch (t: Throwable) {
            PathResult.Error(t.message ?: "Could not create the file")
        }
    }

    fun createDirectory(root: File, relative: String): PathResult {
        val normalized = normalizeRelative(root, relative)
            ?: return PathResult.Error("Invalid name")
        val target = resolve(root, normalized) ?: return PathResult.Error("Invalid path")
        if (target.exists()) return PathResult.Error("A file or folder with that name already exists")
        return try {
            if (target.mkdirs() || target.isDirectory) PathResult.Ok(normalized)
            else PathResult.Error("Could not create the folder")
        } catch (t: Throwable) {
            PathResult.Error(t.message ?: "Could not create the folder")
        }
    }

    fun rename(root: File, relative: String, newName: String): PathResult {
        val normalized = normalizeRelative(root, relative)
            ?: return PathResult.Error("Invalid path")
        val cleanName = newName.trim()
        if (cleanName.isEmpty() || cleanName == "." || cleanName == ".." || cleanName == ".git" ||
            cleanName.contains('/') || cleanName.contains('\\') || cleanName.indexOf('\u0000') >= 0
        ) return PathResult.Error("Invalid name")
        if (cleanName.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES) {
            return PathResult.Error("Name is too long")
        }
        val source = resolve(root, normalized) ?: return PathResult.Error("Invalid path")
        if (!source.exists()) return PathResult.Error("File not found")
        val parentRel = normalized.substringBeforeLast('/', "")
        val newRelative = if (parentRel.isEmpty()) cleanName else "$parentRel/$cleanName"
        val dest = resolve(root, newRelative) ?: return PathResult.Error("Invalid path")
        if (dest.exists()) return PathResult.Error("A file or folder with that name already exists")
        return try {
            if (!source.renameTo(dest)) PathResult.Error("Could not rename")
            else PathResult.Ok(newRelative)
        } catch (t: Throwable) {
            PathResult.Error(t.message ?: "Could not rename")
        }
    }

    fun duplicate(root: File, relative: String): PathResult {
        val normalized = normalizeRelative(root, relative)
            ?: return PathResult.Error("Invalid path")
        val source = resolve(root, normalized) ?: return PathResult.Error("Invalid path")
        if (!source.exists()) return PathResult.Error("File not found")
        val parentRel = normalized.substringBeforeLast('/', "")
        val name = normalized.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        var candidateName: String
        var dest: File
        do {
            candidateName = if (index == 1) "$base copy$ext" else "$base copy $index$ext"
            val candidateRel = if (parentRel.isEmpty()) candidateName else "$parentRel/$candidateName"
            dest = resolve(root, candidateRel) ?: return PathResult.Error("Invalid path")
            index++
        } while (dest.exists() && index < 1000)
        if (dest.exists()) return PathResult.Error("Could not find a free name")
        return try {
            if (source.isDirectory) {
                if (!source.copyRecursively(dest, overwrite = false)) {
                    return PathResult.Error("Could not duplicate the folder")
                }
            } else {
                dest.parentFile?.mkdirs()
                source.copyTo(dest, overwrite = false)
            }
            val relativeDest = if (parentRel.isEmpty()) dest.name else "$parentRel/${dest.name}"
            PathResult.Ok(relativeDest)
        } catch (t: Throwable) {
            runCatching { if (dest.isDirectory) dest.deleteRecursively() else dest.delete() }
            PathResult.Error(t.message ?: "Could not duplicate")
        }
    }

    fun delete(root: File, relative: String): PathResult {
        val normalized = normalizeRelative(root, relative)
            ?: return PathResult.Error("Invalid path")
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull()
            ?: return PathResult.Error("Invalid project folder")
        val target = resolve(root, normalized) ?: return PathResult.Error("Invalid path")
        if (target.path == rootCanonical.path) return PathResult.Error("The project folder can't be deleted here")
        if (hasGitSegment(normalized)) return PathResult.Error(".git is not accessible")
        if (!target.exists()) return PathResult.Error("File not found")
        return try {
            val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (deleted) PathResult.Ok(normalized) else PathResult.Error("Could not delete")
        } catch (t: Throwable) {
            PathResult.Error(t.message ?: "Could not delete")
        }
    }

    fun readText(file: File): String = String(file.readBytes(), Charsets.UTF_8)
}
