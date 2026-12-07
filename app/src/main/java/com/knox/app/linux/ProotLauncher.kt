package com.knox.app.linux

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ProotResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean,
    val error: String? = null,
)

/**
 * Runs a shell command inside Alpine through proot. proot and its loader are
 * executed from the app's native library directory (never copied).
 */
class ProotLauncher(private val context: Context) {

    private val rootfs: File get() = File(context.filesDir, "alpine/rootfs")
    private val nativeDir: String get() = context.applicationInfo.nativeLibraryDir

    suspend fun run(
        workspace: File,
        command: String,
        timeoutSeconds: Int,
        noSeccomp: Boolean,
        onOutput: (String) -> Unit = {},
    ): ProotResult = withContext(Dispatchers.IO) {
        val root = rootfs
        val tmpDir = File(root, "tmp").apply { mkdirs() }
        val script = File(tmpDir, "knox-${UUID.randomUUID()}.sh")
        try {
            script.writeText(". /etc/knox-guard.sh\n$command\n")
        } catch (t: Throwable) {
            return@withContext ProotResult(1, "", false, "Could not write command script: ${t.message}")
        }

        val process = try {
            buildProcess(workspace, script, noSeccomp)
        } catch (t: Throwable) {
            script.delete()
            return@withContext ProotResult(1, "", false, "Could not start proot: ${t.message}")
        }

        val cancellation = coroutineContext[Job]?.invokeOnCompletion {
            runCatching { process.destroyForcibly() }
        }

        try {
            val output = StringBuilder()
            // Read stdout+stderr concurrently while waiting, so a full pipe never deadlocks.
            val reader = launch(Dispatchers.IO) {
                try {
                    process.inputStream.bufferedReader().use { readerStream ->
                        val buffer = CharArray(4096)
                        while (true) {
                            val count = readerStream.read(buffer)
                            if (count < 0) break
                            synchronized(output) { output.appendRange(buffer, 0, count) }
                            onOutput(synchronized(output) { output.toString() })
                        }
                    }
                } catch (t: Throwable) {
                    // Stream closed (process killed).
                }
            }

            val finished = process.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            if (!finished) runCatching { process.destroyForcibly() }
            runCatching { reader.join() }

            val exitCode = try {
                process.exitValue()
            } catch (t: Throwable) {
                1
            }
            val body = synchronized(output) { output.toString() }
            val text = if (finished) {
                body
            } else {
                body + (if (body.isNotEmpty()) "\n" else "") + "Command timed out after ${timeoutSeconds}s"
            }
            ProotResult(exitCode, text, !finished)
        } finally {
            cancellation?.dispose()
            runCatching { if (process.isAlive) process.destroyForcibly() }
            script.delete()
        }
    }

    private fun buildProcess(workspace: File, script: File, noSeccomp: Boolean): Process {
        val proot = File(nativeDir, "libproot.so")
        val loader = File(nativeDir, "libproot-loader.so")
        val prootTmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }

        val command = listOf(
            proot.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "-0",
            "-r", rootfs.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${workspace.absolutePath}:/workspace",
            "-w", "/workspace",
            "/bin/sh", script.absolutePath,
        )

        val builder = ProcessBuilder(command)
        builder.directory(workspace)
        builder.redirectErrorStream(true)

        val env = builder.environment()
        env.clear()
        env["PROOT_TMP_DIR"] = prootTmp.absolutePath
        env["PROOT_LOADER"] = loader.absolutePath
        env["LD_LIBRARY_PATH"] = nativeDir
        env["HOME"] = "/workspace"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env["TMPDIR"] = "/tmp"
        if (noSeccomp) env["PROOT_NO_SECCOMP"] = "1"

        return builder.start()
    }
}
