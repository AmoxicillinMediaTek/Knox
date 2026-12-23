package com.knox.app.skills

import java.io.File

/**
 * Where a skill comes from.
 *
 * @param owner the GitHub user or organisation
 * @param repo the repository name
 * @param ref an optional branch, tag or commit
 * @param path an optional folder inside the repository
 * @param skillName an optional single skill of the repository
 */
data class SkillSource(
    val owner: String,
    val repo: String,
    val ref: String? = null,
    val path: String? = null,
    val skillName: String? = null,
) {
    /** `owner/repo`, the form the user sees. */
    val label: String get() = "$owner/$repo"

    /** The full source, with the ref and the path. */
    fun describe(): String {
        val builder = StringBuilder(label)
        ref?.takeIf { it.isNotBlank() }?.let { builder.append('@').append(it) }
        path?.takeIf { it.isNotBlank() }?.let { builder.append('/').append(it.trim('/')) }
        return builder.toString()
    }
}

/** One file that belongs to a skill. */
data class SkillFile(
    val path: String,
    val sizeBytes: Long,
)

/** A skill that was found in a repository. */
data class DiscoveredSkill(
    /** The final name (unique inside the repository). */
    val name: String,
    /** The name in the frontmatter or the folder name. */
    val originalName: String,
    val description: String,
    /** The folder of the skill inside the repository. */
    val folder: String,
    val files: List<SkillFile>,
    val sizeBytes: Long,
    val hasScripts: Boolean,
    /** True when the skill is too big to install. */
    val tooLarge: Boolean = false,
)

/** A skill that is installed on the device. */
data class InstalledSkill(
    val name: String,
    val description: String,
    val sourceRepo: String,
    val sourceRef: String?,
    val sourcePath: String?,
    val contentHash: String,
    val sizeBytes: Long,
    val fileCount: Int,
    val hasScripts: Boolean,
    val enabled: Boolean,
    val installedAt: Long,
    val updatedAt: Long,
)

/** The result of a repository fetch. */
sealed interface SkillFetchResult {
    data class Success(
        val source: SkillSource,
        val skills: List<DiscoveredSkill>,
        /** The extracted repository. The caller deletes it when it is done. */
        val folder: File,
    ) : SkillFetchResult

    data class Failure(val message: String) : SkillFetchResult
}
