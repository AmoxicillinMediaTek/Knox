package com.knox.app.skills

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * Fetches a public GitHub repository and finds the skills in it.
 *
 * The archive is downloaded from GitHub, extracted into the cache folder and
 * scanned for `SKILL.md` files. Every redirect is checked by hand: only
 * `github.com` and `codeload.github.com` are allowed, at most three hops.
 */
class SkillRepositoryClient(
    context: Context,
    private val httpClient: OkHttpClient,
) {

    private val appContext = context.applicationContext

    /** Downloads the repository and returns the skills it contains. */
    suspend fun fetch(source: SkillSource, only: List<String> = emptyList()): SkillFetchResult =
        withContext(Dispatchers.IO) {
            val target = File(appContext.cacheDir, "skills-fetch/${UUID.randomUUID()}")
            var keep = false
            try {
                val archive = downloadArchive(source, target)
                    ?: return@withContext SkillFetchResult.Failure("The repository could not be downloaded.")
                val skills = discover(archive, source)
                if (skills.isEmpty()) {
                    return@withContext SkillFetchResult.Failure(
                        "No SKILL.md found in ${source.label}",
                    )
                }
                val filtered = filterSkills(skills, only)
                if (filtered.isEmpty()) {
                    return@withContext SkillFetchResult.Failure(
                        "No matching skill found in ${source.label}",
                    )
                }
                keep = true
                SkillFetchResult.Success(source, filtered, archive)
            } catch (ce: CancellationException) {
                throw ce
            } catch (tooLarge: TooLargeException) {
                SkillFetchResult.Failure("This repository is too large")
            } catch (t: Throwable) {
                Log.w(TAG, "Could not fetch the skills of ${source.label}: ${t.message}")
                SkillFetchResult.Failure(t.message ?: "The repository could not be downloaded.")
            } finally {
                if (!keep) runCatching { target.deleteRecursively() }
            }
        }

    /**
     * The archive URLs of a repository, in the order they are tried. The
     * `archive/HEAD.zip` URL redirects to a codeload URL with the real commit.
     */
    private fun archiveUrls(source: SkillSource): List<String> {
        val owner = source.owner
        val repo = source.repo
        val ref = source.ref
        val urls = mutableListOf<String>()
        if (ref.isNullOrBlank()) {
            urls += "https://github.com/$owner/$repo/archive/HEAD.zip"
            urls += "https://github.com/$owner/$repo/archive/refs/heads/main.zip"
            urls += "https://github.com/$owner/$repo/archive/refs/heads/master.zip"
        } else {
            urls += "https://github.com/$owner/$repo/archive/refs/heads/$ref.zip"
            urls += "https://github.com/$owner/$repo/archive/$ref.zip"
        }
        return urls
    }

    /** Downloads and extracts the repository; returns the folder with the files. */
    private suspend fun downloadArchive(source: SkillSource, target: File): File? {
        if (!target.mkdirs()) return null
        for (url in archiveUrls(source)) {
            coroutineContext.ensureActive()
            val result = try {
                downloadTo(url, target)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Could not download $url: ${t.message}")
                DownloadResult.Failed
            }
            when (result) {
                DownloadResult.Ok -> return target
                DownloadResult.TooLarge -> throw TooLargeException()
                DownloadResult.Failed -> Unit
            }
        }
        return null
    }

    /** The result of one download attempt. */
    private enum class DownloadResult { Ok, TooLarge, Failed }

    /** Thrown when the repository archive is bigger than the app allows. */
    class TooLargeException : Exception("This repository is too large")

    /**
     * Downloads one URL into [target]. Every redirect hop is checked, only
     * GitHub hosts are allowed and the size is capped.
     */
    private suspend fun downloadTo(url: String, target: File): DownloadResult {
        var current = url
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            coroutineContext.ensureActive()
            val request = Request.Builder().url(current).build()
            val response = runCatching { httpClient.newCall(request).execute() }.getOrNull()
                ?: return DownloadResult.Failed
            response.use {
                val code = it.code
                if (code in 300..399) {
                    val location = it.header("Location") ?: return DownloadResult.Failed
                    val next = resolve(current, location) ?: return DownloadResult.Failed
                    if (!isAllowedHost(next)) {
                        Log.w(TAG, "Blocked a redirect to $next")
                        return DownloadResult.Failed
                    }
                    current = next
                    hops++
                    continue
                }
                if (!it.isSuccessful) {
                    if (code == 404 || code == 403 || code == 429) {
                        Log.w(TAG, "The archive request failed with $code")
                    }
                    return DownloadResult.Failed
                }
                val body = it.body ?: return DownloadResult.Failed
                val length = body.contentLength()
                if (length > MAX_DOWNLOAD_BYTES) {
                    Log.w(TAG, "The archive is too large: $length bytes")
                    return DownloadResult.TooLarge
                }
                val stream: InputStream = body.byteStream()
                return if (extractZip(stream, target)) {
                    DownloadResult.Ok
                } else {
                    DownloadResult.Failed
                }
            }
        }
        return DownloadResult.Failed
    }

    /** Resolves a redirect against the current URL. */
    private fun resolve(current: String, location: String): String? = runCatching {
        if (location.startsWith("http://") || location.startsWith("https://")) {
            location
        } else if (location.startsWith("//")) {
            "https:$location"
        } else {
            val base = current.substringBeforeLast('/', "https://github.com")
            "$base/${location.trimStart('/')}"
        }
    }.getOrNull()

    /** Only GitHub may be contacted, on every hop. */
    private fun isAllowedHost(url: String): Boolean {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore('@')
            .substringAfterLast(':').lowercase()
        return host == "github.com" || host == "www.github.com" ||
            host == "codeload.github.com" || host == "api.github.com"
    }

    /**
     * Extracts the archive in one pass. The top folder of the archive is
     * removed, paths that leave the target are refused and the limits of the
     * app are kept.
     */
    private suspend fun extractZip(stream: InputStream, target: File): Boolean {
        var files = 0
        var extracted = 0L
        var topFolder: String? = null
        val root = target.canonicalFile
        try {
            ZipInputStream(stream).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (name.isBlank() || name.endsWith("/")) {
                        zip.closeEntry()
                        continue
                    }
                    val segments = name.split('/').filter { it.isNotBlank() }
                    if (segments.isEmpty()) {
                        zip.closeEntry()
                        continue
                    }
                    if (topFolder == null) topFolder = segments.first()
                    val relative = segments.drop(if (topFolder == segments.first()) 1 else 0)
                    if (relative.isEmpty()) {
                        zip.closeEntry()
                        continue
                    }
                    if (relative.any { it == ".git" || it == "node_modules" }) {
                        zip.closeEntry()
                        continue
                    }
                    if (entry.size > MAX_ENTRY_BYTES) {
                        zip.closeEntry()
                        continue
                    }
                    val destination = File(root, relative.joinToString("/"))
                    val canonical = runCatching { destination.canonicalFile }.getOrNull() ?: continue
                    if (canonical.path != root.path &&
                        !canonical.path.startsWith(root.path + File.separator)
                    ) {
                        Log.w(TAG, "Skipped an archive entry outside the target: $name")
                        zip.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        canonical.mkdirs()
                        zip.closeEntry()
                        continue
                    }
                    files++
                    if (files > MAX_FILES) {
                        Log.w(TAG, "The archive has too many files")
                        return false
                    }
                    canonical.parentFile?.mkdirs()
                    canonical.outputStream().use { out ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            extracted += read
                            if (extracted > MAX_EXTRACTED_BYTES) {
                                Log.w(TAG, "The archive is too big")
                                return false
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Could not extract the archive: ${t.message}")
            return false
        }
        return files > 0
    }

    /**
     * Finds the skills in the extracted repository. Every folder with a
     * `SKILL.md` is a skill; its files are the files of that folder and of
     * its subfolders, up to the next skill folder.
     */
    private fun discover(root: File, source: SkillSource): List<DiscoveredSkill> {
        val skillFiles = ArrayList<File>()
        root.walkTopDown()
            .maxDepth(MAX_DEPTH)
            .filter { file ->
                file.isFile && file.name.equals("SKILL.md", ignoreCase = true) &&
                    !file.toRelativeString(root).split('/').any {
                        it == ".git" || it == "node_modules"
                    }
            }
            .forEach { skillFiles += it }
        if (skillFiles.isEmpty()) return emptyList()
        skillFiles.sortBy { it.toRelativeString(root) }
        val limited = skillFiles.take(MAX_SKILLS)

        // The files of a skill are the files of its folder, until the next
        // skill folder starts.
        val allFiles = root.walkTopDown()
            .maxDepth(MAX_DEPTH)
            .filter { it.isFile }
            .filter { file ->
                val relative = file.toRelativeString(root).split('/')
                relative.none { it == ".git" || it == "node_modules" }
            }
            .toList()

        val skills = limited.map { skillFile ->
            val folder = skillFile.parentFile ?: root
            val folderPath = folder.toRelativeString(root)
            val files = allFiles.filter { file ->
                val relative = file.toRelativeString(root)
                relative.startsWith(if (folderPath == ".") "" else "$folderPath/") &&
                    file.absolutePath != skillFile.absolutePath
            }
            val own = buildList {
                add(SkillFile(skillFile.name, skillFile.length()))
                files.forEach { file ->
                    val relative = file.toRelativeString(root)
                    val inside = if (folderPath == ".") relative else relative.removePrefix("$folderPath/")
                    add(SkillFile(inside, file.length()))
                }
            }
            val text = runCatching { skillFile.readText() }.getOrDefault("")
            val meta = SkillFrontmatter.parse(text)
            val fallbackName = folder.name.takeIf { it.isNotBlank() } ?: "skill"
            val name = SkillFrontmatter.normalizeName(meta.name, fallbackName)
            val description = SkillFrontmatter.normalizeDescription(meta.description, text)
            val size = own.sumOf { it.sizeBytes }
            val hasScripts = own.any { file ->
                val lower = file.path.lowercase()
                !lower.endsWith(".md") && !lower.endsWith(".markdown")
            }
            DiscoveredSkill(
                name = name,
                originalName = meta.name ?: fallbackName,
                description = description,
                folder = folderPath,
                files = own.sortedBy { it.path },
                sizeBytes = size,
                hasScripts = hasScripts,
                tooLarge = size > MAX_SKILL_BYTES || own.size > MAX_SKILL_FILES,
            )
        }

        // A name may only be used once: the second one gets a suffix.
        val used = mutableSetOf<String>()
        return skills.map { skill ->
            var name = skill.name
            if (name == SkillFrontmatter.BUILT_IN) {
                name = "$name-2"
            }
            var counter = 2
            while (!used.add(name)) {
                name = "${skill.name}-${counter++}"
            }
            skill.copy(name = name)
        }
    }

    /** Keeps the skills the user asked for. */
    private fun filterSkills(skills: List<DiscoveredSkill>, only: List<String>): List<DiscoveredSkill> {
        if (only.isEmpty()) return skills
        val wanted = only.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return skills
        return skills.filter { skill ->
            wanted.any { want ->
                want == skill.name.lowercase() || want == skill.originalName.lowercase()
            }
        }
    }

    private companion object {
        const val TAG = "SkillClient"
        const val MAX_REDIRECTS = 3
        const val MAX_DEPTH = 8
        const val MAX_SKILLS = 200
        const val MAX_FILES = 5_000
        const val MAX_ENTRY_BYTES = 2L * 1024 * 1024
        const val MAX_DOWNLOAD_BYTES = 50L * 1024 * 1024
        const val MAX_EXTRACTED_BYTES = 150L * 1024 * 1024
        const val MAX_SKILL_BYTES = 5L * 1024 * 1024
        const val MAX_SKILL_FILES = 200
    }
}
