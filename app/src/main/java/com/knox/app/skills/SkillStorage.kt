package com.knox.app.skills

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Installs the skills on the device.
 *
 * A skill lives in `filesDir/skills/<name>/`. It is written into a temporary
 * folder first and then moved into place, so an interrupted install never
 * leaves a half-written skill behind.
 */
class SkillStorage(context: Context) {

    private val appContext = context.applicationContext

    /** The folder that holds every installed skill. */
    val root: File = File(appContext.filesDir, "skills")

    /** The folder of one installed skill, or null when the name is unsafe. */
    fun folderFor(name: String): File? {
        if (!isSafeName(name)) return null
        return try {
            val rootCanonical = root.canonicalFile
            val target = File(rootCanonical, name).canonicalFile
            if (target.path == rootCanonical.path) {
                null
            } else if (target.path.startsWith(rootCanonical.path + File.separator)) {
                target
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Installs a skill from the extracted repository. */
    suspend fun install(
        skill: DiscoveredSkill,
        source: SkillSource,
        extracted: File,
    ): Result<InstalledSkill> = withContext(Dispatchers.IO) {
        runCatching {
            if (skill.tooLarge) {
                error("This skill is too large to install.")
            }
            val target = folderFor(skill.name) ?: error("This skill cannot be installed.")
            val sourceFolder = File(extracted, skill.folder)
            if (!sourceFolder.isDirectory) error("The skill folder is missing.")

            if (!root.exists()) root.mkdirs()
            val temp = File(root, ".tmp-${skill.name}-${System.currentTimeMillis()}")
            temp.deleteRecursively()
            if (!temp.mkdirs()) error("The skill folder could not be created.")

            var fileCount = 0
            var sizeBytes = 0L
            sourceFolder.walkTopDown().forEach { file ->
                if (!file.isFile) return@forEach
                val relative = file.relativeTo(sourceFolder).path
                if (relative.split('/').any { it == ".git" || it == "node_modules" }) return@forEach
                val destination = File(temp, relative)
                destination.parentFile?.mkdirs()
                file.copyTo(destination, overwrite = true)
                fileCount++
                sizeBytes += file.length()
            }
            if (fileCount == 0) {
                temp.deleteRecursively()
                error("The skill has no files.")
            }

            // The old skill is replaced atomically: the new folder is moved
            // into place and the old one is removed afterwards.
            val backup = File(root, ".old-${skill.name}-${System.currentTimeMillis()}")
            val hadOld = target.exists()
            if (hadOld) {
                if (!target.renameTo(backup)) {
                    temp.deleteRecursively()
                    error("The installed skill could not be replaced.")
                }
            }
            if (!temp.renameTo(target)) {
                runCatching { backup.renameTo(target) }
                temp.deleteRecursively()
                error("The skill could not be installed.")
            }
            runCatching { backup.deleteRecursively() }

            val now = System.currentTimeMillis()
            InstalledSkill(
                name = skill.name,
                description = skill.description,
                sourceRepo = source.label,
                sourceRef = source.ref,
                sourcePath = source.path,
                contentHash = hashFolder(target),
                sizeBytes = sizeBytes,
                fileCount = fileCount,
                hasScripts = skill.hasScripts,
                enabled = true,
                installedAt = now,
                updatedAt = now,
            )
        }.onFailure { Log.w(TAG, "Could not install ${skill.name}: ${it.message}") }
    }

    /** Removes an installed skill. */
    suspend fun remove(name: String): Boolean = withContext(Dispatchers.IO) {
        val folder = folderFor(name) ?: return@withContext false
        val removed = runCatching { folder.deleteRecursively() }.getOrDefault(false)
        removed
    }

    /** The files of an installed skill, relative to its folder. */
    fun listFiles(name: String): List<SkillFile> {
        val folder = folderFor(name) ?: return emptyList()
        return folder.walkTopDown()
            .filter { it.isFile }
            .map { SkillFile(it.relativeTo(folder).path, it.length()) }
            .sortedBy { it.path }
            .toList()
    }

    /** Reads one file of an installed skill. */
    fun readFile(name: String, path: String): String? {
        val folder = folderFor(name) ?: return null
        val file = File(folder, path)
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
        val rootCanonical = runCatching { folder.canonicalFile }.getOrNull() ?: return null
        if (!canonical.path.startsWith(rootCanonical.path + File.separator)) return null
        if (!canonical.isFile) return null
        if (canonical.length() > MAX_READABLE_BYTES) return null
        return runCatching { canonical.readText() }.getOrNull()
    }

    /** The content of the `SKILL.md` of an installed skill. */
    fun readSkillMarkdown(name: String): String? {
        val files = listFiles(name)
        val entry = files.firstOrNull { it.path.equals("SKILL.md", ignoreCase = true) }
            ?: files.firstOrNull { it.path.split('/').last().equals("SKILL.md", ignoreCase = true) }
            ?: return null
        return readFile(name, entry.path)
    }

    /**
     * The hash of a skill folder: the SHA-256 over the sorted relative paths
     * and the bytes of every file.
     */
    fun hashFolder(folder: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val files = folder.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(folder).path.replace('\\', '/') }
            .sorted()
        files.forEach { relative ->
            digest.update(relative.toByteArray(Charsets.UTF_8))
            digest.update(0)
            val file = File(folder, relative)
            runCatching {
                file.inputStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
            }
            digest.update(0)
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    /** The hash of an installed skill. */
    fun hashOf(name: String): String? {
        val folder = folderFor(name) ?: return null
        if (!folder.isDirectory) return null
        return hashFolder(folder)
    }

    /** Deletes a temporary folder of a fetch. */
    fun deleteTemp(folder: File) {
        runCatching { folder.deleteRecursively() }
    }

    private fun isSafeName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 64 &&
            name.matches(Regex("^[a-z0-9][a-z0-9-]{0,63}$"))

    private companion object {
        const val TAG = "SkillStorage"
        const val MAX_READABLE_BYTES = 512L * 1024
    }
}
