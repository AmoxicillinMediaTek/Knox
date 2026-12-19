package com.knox.app.linux

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Which proot flags worked during the install-time smoke test. */
enum class ProotConfig {
    /** `--link2symlink` plus `-0` (fake root). */
    NORMAL,

    /** `-0` without `--link2symlink`; the fallback when hardlink emulation fails. */
    NO_LINK;

    companion object {
        /**
         * Maps a stored value to a supported config. Older builds could save
         * `NO_SECCOMP` or `NO_SECCOMP_NO_OPTS`; `PROOT_NO_SECCOMP=1` makes the
         * dynamic loader fail on some devices, and `NO_SECCOMP_NO_OPTS` dropped
         * `-0`, so both are upgraded to [NORMAL].
         */
        fun fromSaved(raw: String?): ProotConfig = when (raw) {
            NO_LINK.name -> NO_LINK
            else -> NORMAL
        }
    }
}

data class ProotResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean,
    val error: String? = null,
    val argv: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
)

data class ProotVersion(val ok: Boolean, val output: String)

/**
 * Runs commands inside Alpine through proot. proot and its loader execute from
 * the app's native library directory. Guest paths (e.g. "/tmp/x.sh") are always
 * passed to the guest; host paths are only used to write/delete files.
 */
class ProotLauncher(private val context: Context) {

    private val rootfs: File get() = File(context.filesDir, "alpine/rootfs")
    private val nativeDir: String get() = context.applicationInfo.nativeLibraryDir

    fun rootfsDir(): File = rootfs

    /** Runs `libproot.so --version` directly and records the output. */
    suspend fun version(): ProotVersion = withContext(Dispatchers.IO) {
        try {
            val builder = ProcessBuilder(File(nativeDir, "libproot.so").absolutePath, "--version")
            builder.redirectErrorStream(true)
            val process = builder.start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val finished = process.waitFor(20, TimeUnit.SECONDS)
            if (!finished) runCatching { process.destroyForcibly() }
            val exit = try {
                process.exitValue()
            } catch (t: Throwable) {
                -1
            }
            ProotVersion(finished && exit == 0, output.trim())
        } catch (t: Throwable) {
            ProotVersion(false, t.message ?: "could not start proot")
        }
    }

    /** Old smoke test as arguments (no script file): /bin/sh -c "..." */
    suspend fun smokeTest(config: ProotConfig): ProotResult = withContext(Dispatchers.IO) {
        val workspace = File(rootfs, "workspace").apply { mkdirs() }
        execute(
            workspace = workspace,
            argvTail = listOf("/bin/sh", "-c", SMOKE_COMMAND),
            timeoutSeconds = 60,
            config = config,
        )
    }

    /**
     * Runs a raw diagnostic command without sourcing the workspace guard, so the
     * self-test can use `/tmp`, `chown`, `apk` and friends.
     */
    suspend fun runSelfTestCommand(
        workspace: File,
        command: String,
        timeoutSeconds: Int,
        config: ProotConfig,
    ): ProotResult = withContext(Dispatchers.IO) {
        execute(
            workspace = workspace,
            argvTail = listOf("/bin/sh", "-c", command),
            timeoutSeconds = timeoutSeconds,
            config = config,
        )
    }

    /** Runs a bash command by writing it to a guest script and running the guest path. */
    suspend fun runScript(
        workspace: File,
        command: String,
        timeoutSeconds: Int,
        config: ProotConfig,
        onOutput: (String) -> Unit,
    ): ProotResult = runGuestScript(
        workspace = workspace,
        scriptBody = ". /etc/knox-guard.sh\n$command\n",
        scriptPrefix = "knox-",
        timeoutSeconds = timeoutSeconds,
        config = config,
        onOutput = onOutput,
    )

    /**
     * Runs a complete IDE run script (already containing the guard, exports and
     * the cd guard) through the same guest-path rule and deletes the host script
     * afterwards. No other file or app data is mounted.
     */
    suspend fun runIdeScript(
        workspace: File,
        scriptBody: String,
        timeoutSeconds: Int,
        config: ProotConfig,
        onOutput: (String) -> Unit,
    ): ProotResult = runGuestScript(
        workspace = workspace,
        scriptBody = scriptBody,
        scriptPrefix = "knox-run-",
        timeoutSeconds = timeoutSeconds,
        config = config,
        onOutput = onOutput,
    )

    private suspend fun runGuestScript(
        workspace: File,
        scriptBody: String,
        scriptPrefix: String,
        timeoutSeconds: Int,
        config: ProotConfig,
        onOutput: (String) -> Unit,
    ): ProotResult = withContext(Dispatchers.IO) {
        val tmpDir = File(rootfs, "tmp").apply { mkdirs() }
        if (!tmpDir.isDirectory || !tmpDir.canWrite()) {
            return@withContext ProotResult(
                exitCode = 1,
                output = "",
                timedOut = false,
                error = "The Alpine /tmp folder is not writable: ${tmpDir.absolutePath}",
            )
        }
        val name = "$scriptPrefix${UUID.randomUUID()}.sh"
        val hostScript = File(tmpDir, name)
        try {
            hostScript.writeText(scriptBody, Charsets.UTF_8)
            hostScript.setReadable(true, false)
            runCatching { Os.chmod(hostScript.absolutePath, 420) } // 0644
            if (!hostScript.exists()) {
                return@withContext ProotResult(1, "", false, "Could not write the command script")
            }
            // Only the guest path is passed as an argument.
            execute(
                workspace = workspace,
                argvTail = listOf("/bin/sh", "/tmp/$name"),
                timeoutSeconds = timeoutSeconds,
                config = config,
                onOutput = onOutput,
            )
        } finally {
            hostScript.delete()
        }
    }

    private suspend fun execute(
        workspace: File,
        argvTail: List<String>,
        timeoutSeconds: Int,
        config: ProotConfig,
        onOutput: (String) -> Unit = {},
    ): ProotResult = withContext(Dispatchers.IO) {
        // Every launch repairs the folders apk/proot need, not just the first one.
        AlpineLayout.ensure(rootfs)
        val tmpDir = File(rootfs, "tmp").apply { mkdirs() }
        val prootTmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        if (!tmpDir.isDirectory || !tmpDir.canWrite() || !prootTmp.isDirectory || !prootTmp.canWrite()) {
            return@withContext ProotResult(
                exitCode = 1,
                output = "",
                timedOut = false,
                error = "proot temp folders are not writable",
            )
        }

        val argv = baseCommand(workspace, config) + argvTail
        val env = baseEnv(prootTmp)
        val process = try {
            buildProcess(workspace, argv, env)
        } catch (t: Throwable) {
            return@withContext ProotResult(1, "", false, "Could not start proot: ${t.message}", argv, env)
        }

        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { process.destroyForcibly() }
        }

        try {
            val output = StringBuilder()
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
            ProotResult(exitCode, text, !finished, null, argv, env)
        } finally {
            cancellation?.dispose()
            runCatching { if (process.isAlive) process.destroyForcibly() }
        }
    }

    private fun baseCommand(workspace: File, config: ProotConfig): List<String> {
        val proot = File(nativeDir, "libproot.so")
        val command = mutableListOf(proot.absolutePath, "--kill-on-exit")
        if (config != ProotConfig.NO_LINK) command.add("--link2symlink")
        // Fake root must never be dropped: apk and the file-ops probe need it.
        command.add("-0")
        command.addAll(
            listOf(
                "-r", rootfs.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${workspace.absolutePath}:/workspace",
                "-w", "/workspace",
            ),
        )
        return command
    }

    private fun baseEnv(prootTmp: File): Map<String, String> {
        val loader = File(nativeDir, "libproot-loader.so")
        val env = mutableMapOf(
            "PROOT_TMP_DIR" to prootTmp.absolutePath,
            "PROOT_LOADER" to loader.absolutePath,
            "LD_LIBRARY_PATH" to nativeDir,
            "HOME" to "/workspace",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM" to "xterm-256color",
            "LANG" to "C.UTF-8",
            "TMPDIR" to "/tmp",
        )
        return env
    }

    private fun buildProcess(workspace: File, argv: List<String>, env: Map<String, String>): Process {
        val builder = ProcessBuilder(argv)
        builder.directory(workspace)
        builder.redirectErrorStream(true)
        val environment = builder.environment()
        environment.clear()
        environment.putAll(env)
        return builder.start()
    }

    companion object {
        const val SMOKE_COMMAND = "echo knox-ok; uname -m; cat /etc/alpine-release"
    }
}
