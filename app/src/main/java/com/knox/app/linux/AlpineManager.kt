package com.knox.app.linux

import android.content.Context
import android.os.Build
import android.system.Os
import com.knox.app.data.prefs.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Downloads, verifies, extracts and smoke-tests Alpine. App-level singleton: the
 * install work runs in [scope] so it survives navigation and ViewModels.
 */
class AlpineManager(
    context: Context,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
) {

    private val appContext = context.applicationContext
    private val alpineDir = File(appContext.filesDir, "alpine")
    private val rootfs = File(alpineDir, "rootfs")
    private val marker = File(alpineDir, ".installed")
    private val launcher = ProotLauncher(appContext)
    private val http = OkHttpClient()

    private val _state = MutableStateFlow(readInstalledState())
    val state: StateFlow<AlpineState> = _state.asStateFlow()

    private var installJob: Job? = null

    init {
        if (_state.value is AlpineState.Ready) {
            runCatching { writeGuardScript() }
        }
    }

    /**
     * Downloads, extracts and checks if the rootfs is missing; otherwise only
     * re-runs the version/smoke checks (the "Retry" action).
     */
    fun install() {
        if (installJob?.isActive == true) return
        installJob = scope.launch { installOrCheck() }
    }

    fun cancel() {
        installJob?.cancel()
        installJob = null
        _state.value = readInstalledState()
    }

    fun delete() {
        installJob?.cancel()
        installJob = null
        runCatching { rootfs.deleteRecursively() }
        runCatching { marker.delete() }
        runCatching { File(alpineDir, "rootfs.tmp").deleteRecursively() }
        runCatching { File(appContext.cacheDir, "alpine-rootfs.tar.gz").delete() }
        _state.value = AlpineState.NotInstalled
    }

    fun reinstall() {
        delete()
        install()
    }

    fun installedSizeBytes(): Long =
        runCatching { rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)

    suspend fun prootConfig(): ProotConfig =
        runCatching { ProotConfig.valueOf(settingsRepository.getAlpineProotConfig()) }
            .getOrDefault(ProotConfig.NORMAL)

    // ------------------------------------------------------------- install

    private suspend fun installOrCheck() {
        try {
            if (!rootfs.exists()) {
                downloadAndExtract()
            }
            runChecksAndFinish()
        } catch (ce: CancellationException) {
            _state.value = readInstalledState()
            throw ce
        } catch (t: Throwable) {
            _state.value = AlpineState.Error(t.message ?: "Install failed", simpleReport(t))
            runCatching { File(alpineDir, "rootfs.tmp").deleteRecursively() }
        }
    }

    private suspend fun downloadAndExtract() {
        val arch = detectArch() ?: throw IOException("This device's ABI is not supported.")
        _state.value = AlpineState.Verifying
        val release = fetchRelease(arch)

        _state.value = AlpineState.Downloading(0f)
        val archive = download(arch, release)

        _state.value = AlpineState.Verifying
        val actual = sha256(archive)
        if (!actual.equals(release.sha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch: expected ${release.sha256}, got $actual")
        }

        _state.value = AlpineState.Extracting
        extract(archive)
        createMountPoints()
        writeResolvConf()
        writeGuardScript()
        runCatching { archive.delete() }
    }

    private suspend fun runChecksAndFinish() {
        _state.value = AlpineState.Verifying

        val versionResult = launcher.version()
        if (!versionResult.ok) {
            _state.value = AlpineState.Error(
                "proot binary cannot run on this device",
                buildReport(emptyList(), versionResult.output),
            )
            return
        }

        val attempts = mutableListOf<Attempt>()
        val ladder = listOf(
            "Normal" to ProotConfig.NORMAL,
            "PROOT_NO_SECCOMP=1" to ProotConfig.NO_SECCOMP,
            "PROOT_NO_SECCOMP=1 without -0/--link2symlink" to ProotConfig.NO_SECCOMP_NO_OPTS,
        )
        for ((name, config) in ladder) {
            val result = launcher.smokeTest(config)
            attempts.add(Attempt(name, config, result))
            if (result.exitCode == 0 && result.output.contains("knox-ok")) {
                runCatching { settingsRepository.setAlpineProotConfig(config.name) }
                val arch = detectArch() ?: "?"
                val version = readAlpineVersion() ?: "latest"
                marker.writeText("version=$version\narch=$arch\n")
                _state.value = AlpineState.Ready(version, arch)
                return
            }
        }

        val last = attempts.last()
        val summary =
            "Smoke test failed after ${attempts.size} attempts (last: ${last.name}, exit code ${last.result.exitCode})."
        _state.value = AlpineState.Error(summary, buildReport(attempts, versionResult.output))
    }

    // -------------------------------------------------------------- report

    private data class Attempt(val name: String, val config: ProotConfig, val result: ProotResult)

    private fun simpleReport(t: Throwable): String =
        (t.message ?: "Install failed") + "\n\n" + t.stackTraceToString()

    private fun buildReport(attempts: List<Attempt>, prootVersion: String): String {
        val sb = StringBuilder()
        sb.appendLine("Alpine install diagnostics")
        sb.appendLine("==========================")
        sb.appendLine()
        sb.appendLine("proot --version: ${prootVersion.ifBlank { "(empty)" }}")
        sb.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        sb.appendLine("Alpine arch chosen: ${detectArch() ?: "unsupported"}")
        sb.appendLine("SDK_INT: ${Build.VERSION.SDK_INT}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("os.version: ${System.getProperty("os.version") ?: "?"}")
        sb.appendLine()

        val nativeDir = appContext.applicationInfo.nativeLibraryDir
        sb.appendLine("nativeLibraryDir: $nativeDir")
        listOf("libproot.so", "libproot-loader.so").forEach { name ->
            val file = File(nativeDir, name)
            sb.appendLine("  $name exists=${file.exists()} size=${file.length()} executable=${file.canExecute()}")
        }
        sb.appendLine()

        val busybox = File(rootfs, "bin/busybox")
        val sh = File(rootfs, "bin/sh")
        sb.appendLine("rootfs exists=${rootfs.exists()}")
        sb.appendLine("rootfs/bin/busybox exists=${busybox.exists()} size=${busybox.length()}")
        sb.appendLine("rootfs/bin/sh exists=${sh.exists()}")
        val shTarget = runCatching { Os.readlink(sh.absolutePath) }.getOrNull()
        sb.appendLine("rootfs/bin/sh -> ${shTarget ?: "(not a symlink or missing)"}")
        sb.appendLine("guest script: not used (smoke test runs /bin/sh -c)")
        sb.appendLine()

        attempts.forEachIndexed { index, attempt ->
            sb.appendLine("--- attempt ${index + 1}: ${attempt.name} (${attempt.config.name}) ---")
            sb.appendLine("argv: ${attempt.result.argv.joinToString(" ")}")
            sb.appendLine("env:")
            attempt.result.env.forEach { (key, value) -> sb.appendLine("  $key=$value") }
            sb.appendLine("exit code: ${attempt.result.exitCode}")
            attempt.result.error?.let { sb.appendLine("spawn error: $it") }
            sb.appendLine("stdout/stderr:")
            sb.appendLine(attempt.result.output)
            sb.appendLine()
        }
        return sb.toString().take(MAX_REPORT)
    }

    // ------------------------------------------------------------ download

    private fun detectArch(): String? = when {
        Build.SUPPORTED_ABIS.contains("arm64-v8a") -> "aarch64"
        Build.SUPPORTED_ABIS.contains("armeabi-v7a") -> "armv7"
        Build.SUPPORTED_ABIS.contains("x86_64") -> "x86_64"
        else -> null
    }

    private data class Release(val file: String, val sha256: String, val version: String)

    private fun fetchRelease(arch: String): Release {
        val base = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch"
        val yaml = http.newCall(Request.Builder().url("$base/latest-releases.yaml").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} fetching releases list")
            response.body!!.string()
        }
        return parseRelease(yaml) ?: throw IOException("No alpine-minirootfs entry for $arch")
    }

    private fun parseRelease(yaml: String): Release? {
        var flavor = ""
        var file = ""
        var sha = ""
        var version = ""
        for (line in yaml.lines()) {
            val trimmed = line.trim()
            val startsEntry = trimmed.startsWith("- flavor:") || trimmed.startsWith("flavor:")
            if (startsEntry) {
                flavor = trimmed.substringAfter("flavor:").trim()
                file = ""
                sha = ""
                version = ""
            } else if (flavor == "alpine-minirootfs") {
                when {
                    trimmed.startsWith("file:") -> file = trimmed.substringAfter("file:").trim().trim('"', '\'')
                    trimmed.startsWith("sha256:") -> sha = trimmed.substringAfter("sha256:").trim().trim('"', '\'')
                    trimmed.startsWith("version:") -> version = trimmed.substringAfter("version:").trim().trim('"', '\'')
                }
            }
            if (flavor == "alpine-minirootfs" && file.isNotEmpty() && sha.isNotEmpty()) {
                return Release(file, sha, version.ifBlank { "latest" })
            }
        }
        return null
    }

    private suspend fun download(arch: String, release: Release): File {
        val base = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch"
        val target = File(appContext.cacheDir, "alpine-rootfs.tar.gz")
        val call = http.newCall(Request.Builder().url("$base/${release.file}").build())
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading rootfs")
                val body = response.body ?: throw IOException("Empty response")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            read += count
                            if (total > 0) {
                                _state.value = AlpineState.Downloading((read.toFloat() / total).coerceIn(0f, 0.99f))
                            }
                        }
                    }
                }
            }
        } finally {
            cancellation?.dispose()
        }
        return target
    }

    private fun extract(archive: File) {
        val tmp = File(alpineDir, "rootfs.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        val destCanonical = tmp.canonicalFile

        GzipCompressorInputStream(archive.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val raw = tar.nextEntry ?: break
                    val entry = raw as? TarArchiveEntry ?: continue
                    val out = File(tmp, entry.name).canonicalFile
                    if (out.path != destCanonical.path &&
                        !out.path.startsWith(destCanonical.path + File.separator)
                    ) {
                        throw IOException("Blocked path traversal in archive: ${entry.name}")
                    }
                    when {
                        entry.isDirectory -> out.mkdirs()

                        entry.isSymbolicLink -> {
                            out.parentFile?.mkdirs()
                            runCatching { Os.symlink(entry.linkName, out.absolutePath) }
                        }

                        entry.isLink -> {
                            val source = File(tmp, entry.linkName)
                            if (source.exists()) {
                                out.parentFile?.mkdirs()
                                runCatching { source.copyTo(out, overwrite = true) }
                            }
                        }

                        entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO -> Unit

                        else -> {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { output -> tar.copyTo(output) }
                            val mode = entry.mode and 0xFFF
                            if (mode != 0) runCatching { Os.chmod(out.absolutePath, mode) }
                        }
                    }
                }
            }
        }

        if (rootfs.exists()) rootfs.deleteRecursively()
        if (!tmp.renameTo(rootfs)) throw IOException("Could not move extracted rootfs into place")
    }

    private fun createMountPoints() {
        listOf("dev", "proc", "sys", "tmp", "workspace", "etc").forEach { File(rootfs, it).mkdirs() }
    }

    private fun writeResolvConf() {
        File(rootfs, "etc").mkdirs()
        File(rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
    }

    private fun writeGuardScript() {
        val etc = File(rootfs, "etc").apply { mkdirs() }
        val guard = File(etc, "knox-guard.sh")
        guard.writeText(GUARD_SCRIPT)
        runCatching { Os.chmod(guard.absolutePath, 493) } // 0755
    }

    private fun readAlpineVersion(): String? =
        runCatching { File(rootfs, "etc/alpine-release").readText().trim() }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun readInstalledState(): AlpineState {
        return try {
            if (!marker.exists() || !rootfs.exists()) {
                AlpineState.NotInstalled
            } else {
                val lines = marker.readLines()
                val version = lines.firstOrNull { it.startsWith("version=") }?.substringAfter("=") ?: "?"
                val arch = lines.firstOrNull { it.startsWith("arch=") }?.substringAfter("=") ?: "?"
                AlpineState.Ready(version, arch)
            }
        } catch (t: Throwable) {
            AlpineState.NotInstalled
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private companion object {
        const val MAX_REPORT = 20_000

        val GUARD_SCRIPT = """
cd() {
  _t="${'$'}{1:-/workspace}"
  [ "${'$'}_t" = "-" ] && _t="${'$'}{OLDPWD:-/workspace}"
  _r="${'$'}(command cd -P -- "${'$'}_t" 2>/dev/null && pwd -P)" || { echo "cd: ${'$'}_t: No such file or directory" >&2; return 1; }
  case "${'$'}_r" in
    /workspace|/workspace/*) command cd -P -- "${'$'}_r" ;;
    *) echo "cd: blocked. Only /workspace and its subfolders are allowed" >&2; return 1 ;;
  esac
}
"""
    }
}
