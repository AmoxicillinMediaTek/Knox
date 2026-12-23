package com.knox.app.skills

import android.content.Context
import android.util.Log
import com.knox.app.data.db.SkillDao
import com.knox.app.data.db.SkillEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The skills of the app: the built-in one and the ones the user installed.
 *
 * The built-in skill lives in the assets and is never listed in the settings
 * and never offered to the model as a normal skill; it is only loaded through
 * `load_skill` with the name `knox`.
 */
class SkillRepository(
    context: Context,
    private val skillDao: SkillDao,
    private val storage: SkillStorage,
    private val client: SkillRepositoryClient,
) {

    private val appContext = context.applicationContext

    /** Every installed skill. */
    fun observeAll(): Flow<List<InstalledSkill>> =
        skillDao.observeAll().map { rows -> rows.map { it.toInstalled() } }

    /** The skills the user enabled. */
    suspend fun enabledSkills(): List<InstalledSkill> =
        skillDao.getEnabled().map { it.toInstalled() }

    /** One installed skill. */
    suspend fun get(name: String): InstalledSkill? =
        skillDao.getByName(name)?.toInstalled()

    /** Fetches a repository and returns the skills it contains. */
    suspend fun fetch(source: SkillSource, only: List<String>): SkillFetchResult =
        client.fetch(source, only)

    /** Installs a skill and stores it in the database. */
    suspend fun install(
        skill: DiscoveredSkill,
        source: SkillSource,
        extracted: File,
    ): Result<InstalledSkill> {
        val result = storage.install(skill, source, extracted)
        result.onSuccess { installed ->
            val existing = skillDao.getByName(installed.name)
            skillDao.upsert(
                SkillEntity(
                    name = installed.name,
                    description = installed.description,
                    sourceRepo = installed.sourceRepo,
                    sourceRef = installed.sourceRef,
                    sourcePath = installed.sourcePath,
                    contentHash = installed.contentHash,
                    sizeBytes = installed.sizeBytes,
                    fileCount = installed.fileCount,
                    hasScripts = installed.hasScripts,
                    enabled = existing?.enabled ?: true,
                    installedAt = existing?.installedAt ?: installed.installedAt,
                    updatedAt = installed.updatedAt,
                ),
            )
        }
        return result
    }

    /** Removes a skill from the device and from the database. */
    suspend fun remove(name: String) {
        storage.remove(name)
        skillDao.deleteByName(name)
    }

    /** Enables or disables a skill. A disabled skill is never loaded. */
    suspend fun setEnabled(name: String, enabled: Boolean) {
        skillDao.setEnabled(name, enabled, System.currentTimeMillis())
    }

    /** The result of an update. */
    sealed interface UpdateResult {
        data class Updated(val skill: InstalledSkill) : UpdateResult
        data object UpToDate : UpdateResult
        data class Failed(val message: String) : UpdateResult
    }

    /** Downloads the stored source again and replaces the skill when it changed. */
    suspend fun update(name: String): UpdateResult {
        val stored = skillDao.getByName(name) ?: return UpdateResult.Failed("The skill is not installed.")
        val source = SkillSource(
            owner = stored.sourceRepo.substringBefore('/'),
            repo = stored.sourceRepo.substringAfter('/', ""),
            ref = stored.sourceRef,
            path = stored.sourcePath,
        )
        if (source.repo.isBlank()) return UpdateResult.Failed("The source of the skill is unknown.")
        val fetched = client.fetch(source, listOf(name))
        if (fetched is SkillFetchResult.Failure) return UpdateResult.Failed(fetched.message)
        val success = fetched as SkillFetchResult.Success
        val skill = success.skills.firstOrNull { it.name == name || it.originalName == name }
            ?: return UpdateResult.Failed("The skill is not in the repository any more.")
        val installed = storage.install(skill, success.source, success.folder)
        storage.deleteTemp(success.folder)
        return installed.fold(
            onSuccess = { fresh ->
                val hashChanged = fresh.contentHash != stored.contentHash
                skillDao.upsert(
                    fresh.toEntity(
                        enabled = stored.enabled,
                        installedAt = stored.installedAt,
                    ),
                )
                if (hashChanged) UpdateResult.Updated(fresh) else UpdateResult.UpToDate
            },
            onFailure = { UpdateResult.Failed(it.message ?: "The skill could not be updated.") },
        )
    }

    /** The text of the built-in skill. */
    fun coreSkillText(): String? = runCatching {
        appContext.assets.open("skills/$CORE_NAME/SKILL.md").bufferedReader().use { it.readText() }
    }.getOrNull()

    /** The `SKILL.md` of an installed skill. */
    fun userSkillText(name: String): String? = storage.readSkillMarkdown(name)

    /** The files of an installed skill. */
    fun listFiles(name: String): List<SkillFile> = storage.listFiles(name)

    /** Deletes the extracted repository of a fetch. */
    fun deleteTemp(folder: File) {
        storage.deleteTemp(folder)
    }

    /** The hash of a skill of a downloaded repository. */
    fun hashOf(skill: DiscoveredSkill, extracted: File): String? {
        val folder = File(extracted, skill.folder)
        if (!folder.isDirectory) return null
        return storage.hashFolder(folder)
    }

    /** The installed skill with the exact name, ignoring the case. */
    suspend fun findByName(name: String): InstalledSkill? {
        val exact = skillDao.getByName(name)
        if (exact != null) return exact.toInstalled()
        return skillDao.getAll()
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.toInstalled()
    }

    /**
     * Copies an installed skill into the workspace of a chat, so the model can
     * read the files with the normal file tools. The copy is skipped when the
     * files are already the same.
     */
    suspend fun copyToWorkspace(name: String, workspace: File): Boolean =
        withContext(Dispatchers.IO) {
            val installed = findByName(name) ?: return@withContext false
            val source = storage.folderFor(installed.name) ?: return@withContext false
            if (!source.isDirectory) return@withContext false
            val targetRoot = File(workspace, ".knox/skills/${installed.name}")
            try {
                val rootCanonical = targetRoot.canonicalFile
                val workspaceCanonical = workspace.canonicalFile
                if (!rootCanonical.path.startsWith(workspaceCanonical.path + File.separator)) {
                    return@withContext false
                }
                val currentHash = if (targetRoot.isDirectory) storage.hashFolder(targetRoot) else ""
                if (currentHash.isNotEmpty() && currentHash == installed.contentHash) {
                    excludeFromGit(workspace)
                    return@withContext true
                }
                val temp = File(workspace, ".knox/skills/.tmp-${installed.name}-${System.currentTimeMillis()}")
                temp.deleteRecursively()
                temp.mkdirs()
                source.walkTopDown().forEach { file ->
                    if (!file.isFile) return@forEach
                    if (file.length() > MAX_COPY_BYTES) return@forEach
                    val relative = file.relativeTo(source).path
                    if (relative.split('/').any { it == ".git" || it == "node_modules" }) return@forEach
                    val destination = File(temp, relative)
                    destination.parentFile?.mkdirs()
                    runCatching { file.copyTo(destination, overwrite = true) }
                }
                val old = File(workspace, ".knox/skills/.old-${installed.name}")
                old.deleteRecursively()
                if (targetRoot.exists()) {
                    runCatching { targetRoot.renameTo(old) }
                }
                if (!temp.renameTo(targetRoot)) {
                    runCatching { old.renameTo(targetRoot) }
                    temp.deleteRecursively()
                    return@withContext false
                }
                old.deleteRecursively()
                excludeFromGit(workspace)
                true
            } catch (t: Throwable) {
                Log.w(TAG, "Could not copy the skill ${installed.name}: ${t.message}")
                false
            }
        }

    /** Keeps the skill folder out of the git history of the workspace. */
    private fun excludeFromGit(workspace: File) {
        runCatching {
            val gitDir = File(workspace, ".git")
            if (!gitDir.isDirectory) return@runCatching
            val exclude = File(gitDir, "info/exclude")
            exclude.parentFile?.mkdirs()
            val current = if (exclude.isFile) exclude.readText() else ""
            if (current.lines().any { it.trim() == ".knox/" }) return@runCatching
            val next = if (current.isEmpty()) ".knox/\n" else current.trimEnd() + "\n.knox/\n"
            exclude.writeText(next)
        }
    }

    /**
     * The text of the `load_skill` tool description. It lists the enabled
     * skills with their descriptions and never the built-in one.
     */
    suspend fun toolDescription(): String {
        val builder = StringBuilder()
        builder.append(
            "Load the full instructions of a skill by name. Before your first use of any other " +
                "tool in a conversation, load the built-in skill \"knox\" once and follow it. " +
                "Also load a skill when the user's task matches its description. Available skills:",
        )
        val skills = enabledSkills()
        if (skills.isEmpty()) {
            builder.append("\n(none)")
            return builder.toString()
        }
        var used = builder.length
        var shown = 0
        var truncated = 0
        for (skill in skills) {
            if (skill.name.equals(CORE_NAME, ignoreCase = true)) continue
            val description = skill.description.take(200)
            val line = "\n- ${skill.name}: $description"
            if (used + line.length > MAX_DESCRIPTION_BYTES) {
                truncated++
                continue
            }
            builder.append(line)
            used += line.length
            shown++
        }
        if (truncated > 0) {
            builder.append("\n... and $truncated more; call load_skill with an exact name")
        }
        if (shown == 0) {
            builder.append("\n(none)")
        }
        return builder.toString()
    }

    companion object {
        /** The name of the built-in skill. */
        const val CORE_NAME = "knox"

        private const val TAG = "SkillRepository"
        private const val MAX_COPY_BYTES = 5L * 1024 * 1024
        private const val MAX_DESCRIPTION_BYTES = 6 * 1024
    }
}

/** Maps a database row to the skill the app uses. */
private fun SkillEntity.toInstalled(): InstalledSkill = InstalledSkill(
    name = name,
    description = description,
    sourceRepo = sourceRepo,
    sourceRef = sourceRef,
    sourcePath = sourcePath,
    contentHash = contentHash,
    sizeBytes = sizeBytes,
    fileCount = fileCount,
    hasScripts = hasScripts,
    enabled = enabled,
    installedAt = installedAt,
    updatedAt = updatedAt,
)

/** Maps an installed skill to a database row. */
private fun InstalledSkill.toEntity(enabled: Boolean, installedAt: Long): SkillEntity = SkillEntity(
    name = name,
    description = description,
    sourceRepo = sourceRepo,
    sourceRef = sourceRef,
    sourcePath = sourcePath,
    contentHash = contentHash,
    sizeBytes = sizeBytes,
    fileCount = fileCount,
    hasScripts = hasScripts,
    enabled = enabled,
    installedAt = installedAt,
    updatedAt = updatedAt,
)
