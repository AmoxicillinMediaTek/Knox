package com.knox.app.linux

import android.system.Os
import java.io.File

/**
 * Host-side layout of the Alpine rootfs. apk needs its cache, key and
 * database folders to exist and be writable before it can even parse a
 * repository index; proot does not create them for us.
 */
internal object AlpineLayout {

    private val dirs = listOf(
        "dev",
        "proc",
        "sys",
        "etc",
        "etc/apk",
        "etc/apk/cache",
        "etc/apk/keys",
        "lib/apk",
        "lib/apk/db",
        "root",
        "run",
        "tmp",
        "var",
        "var/cache/apk",
        "var/lib",
        "var/tmp",
        "workspace",
    )

    /** Creates every host folder, fixes permissions inertly and seeds repositories. */
    fun ensure(rootfs: File) {
        if (!rootfs.exists()) return
        dirs.forEach { relative ->
            val dir = File(rootfs, relative)
            if (!dir.isDirectory) dir.mkdirs()
            // 0755 for everything except the two temporary folders (1777 sticky).
            val mode = if (relative == "tmp" || relative == "var/tmp") 0x3FF else 0x1ED
            runCatching { Os.chmod(dir.absolutePath, mode) }
        }

        val etc = File(rootfs, "etc").apply { mkdirs() }
        val repositories = File(etc, "apk/repositories")
        if (!repositories.exists()) {
            repositories.parentFile?.mkdirs()
            val branch = runCatching { File(rootfs, "etc/alpine-release").readText().trim() }
                .getOrNull()
                ?.split('.')
                ?.take(2)
                ?.joinToString(".")
                ?.takeIf { it.isNotBlank() }
                ?.let { "v$it" }
                ?: ALPINE_RECOMMENDED_RELEASE
            repositories.writeText(
                "https://dl-cdn.alpinelinux.org/alpine/$branch/main\n" +
                    "https://dl-cdn.alpinelinux.org/alpine/$branch/community\n",
            )
        }
        runCatching { Os.chmod(repositories.absolutePath, 0x1A4) } // 0644
    }
}
