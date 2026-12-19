package com.knox.app.ide.git

import android.content.Context
import org.eclipse.jgit.internal.storage.file.WindowCache
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.storage.file.WindowCacheConfig
import java.io.File
import java.net.URI

/**
 * Process-wide JGit setup. Called lazily before the first Git use. The app's
 * own filesDir/ide/home is the JGit user home so nothing is read from or
 * written to the real home directory.
 */
object GitEnvironment {
    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            val home = File(app.filesDir, "ide/home").apply { mkdirs() }
            runCatching { System.setProperty("user.home", home.absolutePath) }
            runCatching {
                val config = WindowCacheConfig().apply {
                    setPackedGitLimit(8L * 1024L * 1024L)
                    setPackedGitWindowSize(128 * 1024)
                    setPackedGitMMAP(false)
                    setStreamFileThreshold(5 * 1024L * 1024L)
                }
                WindowCache.reconfigure(config)
            }
            initialized = true
        }
    }

    /** core.filemode=false, on a freshly initialized or cloned repository. */
    fun fileModeOff(repository: Repository) {
        runCatching {
            repository.config.setBoolean("core", null, "filemode", false)
            repository.config.save()
        }
    }

    /** Null when [url] is a supported https URL, otherwise the user-facing error. */
    fun validateUrl(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return "Repository URL is required."
        val lower = trimmed.lowercase()
        if (lower.startsWith("ssh://") || lower.startsWith("git@") || lower.contains("git@")) {
            return "SSH isn't supported. Use an https:// URL and an access token."
        }
        if (!lower.startsWith("https://")) {
            return "Only https:// repository URLs are supported."
        }
        return null
    }

    fun hostOf(url: String): String? = runCatching {
        URI(url.trim()).host?.lowercase()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Folder name suggestion from a clone URL. */
    fun folderNameFromUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val last = trimmed.substringAfterLast('/').substringBefore(".git")
        return last.ifBlank { "project" }
    }
}