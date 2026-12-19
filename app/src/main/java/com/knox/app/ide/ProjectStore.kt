package com.knox.app.ide

import android.content.Context
import com.knox.app.data.db.ChatDao
import com.knox.app.data.db.ProjectDao
import com.knox.app.data.db.ProjectEntity
import com.knox.app.data.db.RunConfigDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom

/**
 * Owns standalone projects under filesDir/projects and their Room rows.
 * Chat workspaces live under filesDir/workspaces and are never deleted here.
 */
class ProjectStore(
    context: Context,
    private val projectDao: ProjectDao,
    private val chatDao: ChatDao,
    private val runConfigDao: RunConfigDao,
) {
    private val appContext = context.applicationContext
    val root: File = File(appContext.filesDir, "projects")

    private val random = SecureRandom()

    fun dirFor(dirName: String): File? {
        if (dirName.isBlank()) return null
        return try {
            val rootCanonical = root.canonicalFile
            val target = File(root, dirName).canonicalFile
            if (target.path != rootCanonical.path &&
                target.path.startsWith(rootCanonical.path + File.separator)
            ) target else null
        } catch (_: Throwable) {
            null
        }
    }

    fun newDirName(name: String): String {
        val base = ProjectFiles.sanitizeName(name)
        if (!root.exists()) root.mkdirs()
        var attempt = 0
        while (attempt < 50) {
            val suffix = buildString {
                val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
                repeat(6) { append(chars[random.nextInt(chars.length)]) }
            }
            val candidate = "$base-$suffix"
            if (!File(root, candidate).exists()) return candidate
            attempt++
        }
        return "$base-${System.currentTimeMillis().toString(36).takeLast(6)}"
    }

    suspend fun createProject(name: String, addReadmeGitignore: Boolean): ProjectEntity? =
        withContext(Dispatchers.IO) {
            val cleanName = name.trim()
            if (cleanName.isEmpty()) return@withContext null
            val now = System.currentTimeMillis()
            val dirName = newDirName(cleanName)
            val dir = dirFor(dirName) ?: return@withContext null
            if (!dir.exists() && !dir.mkdirs()) return@withContext null
            if (addReadmeGitignore) {
                runCatching {
                    File(dir, "README.md").writeText("# $cleanName\n", Charsets.UTF_8)
                    File(dir, ".gitignore").writeText(
                        "build/\n.gradle/\nnode_modules/\ndist/\nout/\n*.class\n*.log\n",
                        Charsets.UTF_8,
                    )
                }
            }
            val id = projectDao.insert(
                ProjectEntity(
                    name = cleanName,
                    dirName = dirName,
                    createdAt = now,
                    lastOpenedAt = now,
                ),
            )
            projectDao.getById(id)
        }

    /** Inserts a row for an already cloned folder. */
    suspend fun addClonedProject(name: String, dirName: String): ProjectEntity? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val id = projectDao.insert(
                ProjectEntity(name = name, dirName = dirName, createdAt = now, lastOpenedAt = now),
            )
            projectDao.getById(id)
        }

    suspend fun renameProject(project: ProjectEntity, newName: String): ProjectEntity? =
        withContext(Dispatchers.IO) {
            val clean = newName.trim()
            if (clean.isEmpty()) return@withContext null
            val oldDir = dirFor(project.dirName)
            val base = ProjectFiles.sanitizeName(clean)
            val suffix = project.dirName.substringAfterLast('-', "")
            val candidateDirName = if (suffix.length == 6) "$base-$suffix" else newDirName(clean)
            val candidateDir = dirFor(candidateDirName)
            var finalDirName = project.dirName
            if (oldDir != null && oldDir.isDirectory && candidateDir != null &&
                candidateDirName != project.dirName && !candidateDir.exists() &&
                oldDir.renameTo(candidateDir)
            ) {
                finalDirName = candidateDirName
            }
            val updated = project.copy(name = clean, dirName = finalDirName)
            projectDao.update(updated)
            projectDao.getById(updated.id)
        }

    /** Deletes a standalone project folder, its row and its run configs. Chats are kept. */
    suspend fun deleteProject(project: ProjectEntity): Boolean = withContext(Dispatchers.IO) {
        val dir = dirFor(project.dirName)
        if (dir != null && dir.exists()) {
            val rootCanonical = runCatching { root.canonicalFile }.getOrNull()
            if (rootCanonical == null || dir.path != rootCanonical.path) {
                runCatching { dir.deleteRecursively() }
            }
        }
        runConfigDao.deleteByProject("proj:${project.id}")
        projectDao.deleteById(project.id)
        true
    }

    suspend fun touch(projectId: Long) {
        runCatching { projectDao.touch(projectId, System.currentTimeMillis()) }
    }

    suspend fun latestChatForProject(projectId: Long): Long? =
        runCatching { chatDao.latestForProject(projectId)?.id }.getOrNull()
}
