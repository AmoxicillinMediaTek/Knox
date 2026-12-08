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
 * Downloads, verifies, extracts and self-tests Alpine. App-level singleton: the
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

    private val _selfTest = MutableStateFlow(ApkSelfTestResult())
    val selfTest: StateFlow<ApkSelfTestResult> = _selfTest.asStateFlow()

    private var installJob: Job? = null
    private var selfTestJob: Job? = null

    init {
        if (_state.value is AlpineState.Ready) {
            AlpineLayout.ensure(rootfs)
            runCatching { writeGuardScript() }
        }
        selfTestJob = scope.launch {
            val stored = runCatching { settingsRepository.getAlpineSelfTest() }.getOrDefault(ApkSelfTestResult())
            _selfTest.value = stored
            if (_state.value is AlpineState.Ready &&
                (stored.versionCode != appVersionCode() ||
                    stored.status == ApkPackageManagerStatus.TESTING)
            ) {
                runSelfTestInternal()
            }
        }
    }

    /**
     * Downloads, extracts and checks if the rootfs is missing; otherwise only
     * re-runs the checks and the apk self-test (the "Retry" action).
     */
    fun install(release: String = DEFAULT_RELEASE) {
        if (installJob?.isActive == true) return
        installJob = scope.launch { installOrCheck(release) }
    }

    fun reinstall(release: String? = null) {
        val target = release ?: markerRelease() ?: DEFAULT_RELEASE
        delete()
        install(target)
    }

    fun cancel() {
        installJob?.cancel()
        installJob = null
        selfTestJob?.cancel()
        selfTestJob = null
        _state.value = readInstalledState()
    }

    fun delete() {
        installJob?.cancel()
        installJob = null
        selfTestJob?.cancel()
        selfTestJob = null
        runCatching { rootfs.deleteRecursively() }
        runCatching { marker.delete() }
        runCatching { File(alpineDir, "rootfs.tmp").deleteRecursively() }
        runCatching { File(appContext.cacheDir, "alpine-rootfs.tar.gz").delete() }
        _selfTest.value = ApkSelfTestResult()
        scope.launch { runCatching { settingsRepository.clearAlpineSelfTest() } }
        _state.value = AlpineState.NotInstalled
    }

    fun installedSizeBytes(): Long =
        runCatching { rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)

    suspend fun prootConfig(): ProotConfig =
        ProotConfig.fromSaved(settingsRepository.getAlpineProotConfig())

    /** Runs the full flash-style self-test ladder in the app scope. */
    fun runSelfTest() {
        if (_state.value !is AlpineState.Ready) return
        if (selfTestJob?.isActive == true || installJob?.isActive == true) return
        selfTestJob = scope.launch { runSelfTestInternal() }
    }

    // ------------------------------------------------------------- install

    private suspend fun installOrCheck(release: String) {
        try {
            if (!rootfs.exists()) {
                downloadAndExtract(release)
            }
            AlpineLayout.ensure(rootfs)
            runChecksAndFinish(release)
        } catch (ce: CancellationException) {
            _state.value = readInstalledState()
            throw ce
        } catch (t: Throwable) {
            _state.value = AlpineState.Error(t.message ?: "Install failed", simpleReport(t))
            runCatching { File(alpineDir, "rootfs.tmp").deleteRecursively() }
        }
    }

    private suspend fun downloadAndExtract(release: String) {
        val arch = detectArch() ?: throw IOException("This device's ABI is not supported.")
        _state.value = AlpineState.Verifying
        val model = fetchRelease(arch, release)

        _state.value = AlpineState.Downloading(0f)
        val archive = download(arch, release, model)

        _state.value = AlpineState.Verifying
        val actual = sha256(archive)
        if (!actual.equals(model.sha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch: expected ${model.sha256}, got $actual")
        }

        _state.value = AlpineState.Extracting
        extract(archive)
        AlpineLayout.ensure(rootfs)
        createMountPoints()
        writeResolvConf()
        writeGuardScript()
        runCatching { archive.delete() }
    }

    private suspend fun runChecksAndFinish(release: String) {
        _state.value = AlpineState.Verifying

        val versionResult = launcher.version()
        if (!versionResult.ok) {
            _state.value = AlpineState.Error(
                "proot binary cannot run on this device",
                buildDiagnostics(versionResult.output),
            )
            return
        }

        val arch = detectArch() ?: "?"
        val version = readAlpineVersion() ?: "latest"
        val installedRelease = markerRelease() ?: release
        marker.writeText("version=$version\narch=$arch\nrelease=$installedRelease\n")
        _state.value = AlpineState.Ready(version, arch)

        // Successful install: leave the state Ready and diagnose apk separately.
        runSelfTestInternal()
    }

    // ------------------------------------------------------------ self-test

    private data class Rung(
        val name: String,
        val config: ProotConfig,
        val rewriteHttp: Boolean,
        val full: Boolean,
    )

    private suspend fun runSelfTestInternal() {
        if (rootfs.exists()) AlpineLayout.ensure(rootfs)
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + TOTAL_TIMEOUT_MS
        val previous = runCatching { settingsRepository.getAlpineSelfTest() }.getOrDefault(ApkSelfTestResult())

        _selfTest.value = ApkSelfTestResult(
            status = ApkPackageManagerStatus.TESTING,
            rung = previous.rung,
            timestampMs = startedAt,
            report = previous.report,
            versionCode = appVersionCode(),
            apkVersion = previous.apkVersion,
        )
        runCatching { settingsRepository.setAlpineSelfTest(_selfTest.value) }

        val originalRepositories = readRepositories()
        val savedConfig = ProotConfig.fromSaved(
            runCatching { settingsRepository.getAlpineProotConfig() }.getOrDefault(ProotConfig.NORMAL.name),
        )
        val rungs = buildRungs(savedConfig)
        val workspace = File(appContext.cacheDir, "selftest-ws").apply { deleteRecursively(); mkdirs() }
        val report = StringBuilder()
        report.appendLine("Alpine package manager self-test")
        report.appendLine("================================")
        report.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        report.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        report.appendLine("Alpine arch: ${detectArch() ?: "unsupported"}")
        report.appendLine("SDK_INT: ${Build.VERSION.SDK_INT}")
        report.appendLine("Saved proot config: ${savedConfig.name}")
        report.appendLine("Started: ${formatTime(startedAt)}")
        report.appendLine()

        var passing: Rung? = null
        var apkVersion = previous.apkVersion

        try {
            for (rung in rungs) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() >= deadline) {
                    report.appendLine("Stopped: total self-test timeout reached.")
                    break
                }
                applyRepositories(rung.rewriteHttp, originalRepositories)
                report.appendLine(
                    "--- ${rung.name}: proot=${rung.config.name}, " +
                        "repositories=${if (rung.rewriteHttp) "http" else "original"}, " +
                        "steps=${if (rung.full) "1-6" else "2,5"} ---",
                )

                val stepNumbers = if (rung.full) listOf(1, 2, 3, 4, 5, 6) else listOf(2, 5)
                var passed = true
                var step5Passed = false

                for (number in stepNumbers) {
                    currentCoroutineContext().ensureActive()
                    if (number == 6 && !step5Passed) {
                        report.appendLine("Step 6 skipped: apk update did not pass.")
                        continue
                    }
                    val remainingMs = deadline - System.currentTimeMillis()
                    if (remainingMs <= 0) {
                        report.appendLine("Step $number skipped: total self-test timeout reached.")
                        passed = false
                        break
                    }
                    val timeout = minOf(STEP_TIMEOUT_MS / 1000.0, remainingMs / 1000.0).toInt().coerceAtLeast(1)
                    val result = runStep(number, workspace, rung.config, timeout)
                    report.appendLine(
                        "step $number (${stepTitle(number)}): exit=${result.exitCode}" +
                            if (result.timedOut) " TIMEOUT" else "",
                    )
                    report.appendLine(result.output.take(STEP_OUTPUT_CAP).ifBlank { "(no output)" })
                    report.appendLine()

                    when (number) {
                        1 -> {
                            val ok = result.exitCode == 0 && result.output.contains("knox-ok")
                            passed = passed && ok
                            apkVersion = extractApkVersion(result.output) ?: apkVersion
                        }

                        2 -> passed = passed && probePassed(result)

                        5 -> {
                            step5Passed = result.exitCode == 0 && result.output.contains("apk=0")
                            passed = passed && step5Passed
                        }

                        6 -> {
                            // Step 6 is diagnostic only; a failure does not reject the rung.
                            report.appendLine(
                                if (result.output.contains("add=0")) {
                                    "tree package test: ok"
                                } else {
                                    "tree package test: failed"
                                },
                            )
                            report.appendLine()
                        }
                    }
                }

                // Only steps 1/2/5 decide whether a rung is usable. Step 6 is opt-in.
                if (passed) {
                    passing = rung
                    report.appendLine("Result: ${rung.name} passed (steps 1, 2 and 5).")
                    break
                }
                report.appendLine("Result: ${rung.name} failed.")
                report.appendLine()
                if (step5Passed && !rung.full && apkVersion.isBlank()) {
                    report.appendLine("(apk update passed; version still unknown.)")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            report.appendLine()
            report.appendLine("Self-test stopped early: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            if (passing == null || !passing.rewriteHttp) restoreRepositories(originalRepositories)
            runCatching { workspace.deleteRecursively() }
        }

        if (passing != null) {
            runCatching { settingsRepository.setAlpineProotConfig(passing.config.name) }
            report.appendLine()
            report.appendLine("Saved proot config: ${passing.config.name}")
        } else {
            report.appendLine()
            report.appendLine("No rung passed. Saved proot config kept; repositories restored.")
        }

        val result = ApkSelfTestResult(
            status = if (passing != null) {
                ApkPackageManagerStatus.WORKING
            } else {
                ApkPackageManagerStatus.NOT_WORKING
            },
            rung = passing?.name,
            timestampMs = System.currentTimeMillis(),
            report = report.toString().take(MAX_REPORT),
            versionCode = appVersionCode(),
            apkVersion = apkVersion,
        )
        _selfTest.value = result
        runCatching { settingsRepository.setAlpineSelfTest(result) }
    }

    private fun buildRungs(saved: ProotConfig): List<Rung> {
        val seccomp = saved.withSeccomp()
        val noLink = seccomp.withoutLink()
        return listOf(
            Rung("R1", saved, rewriteHttp = false, full = true),
            Rung("R2", saved, rewriteHttp = true, full = false),
            Rung("R3", seccomp, rewriteHttp = true, full = false),
            Rung("R4", noLink, rewriteHttp = true, full = false),
        ).distinctBy { "${it.config.name}:${it.rewriteHttp}" }
    }

    private fun ProotConfig.withSeccomp(): ProotConfig = when (this) {
        ProotConfig.NORMAL -> ProotConfig.NO_SECCOMP
        else -> this
    }

    private fun ProotConfig.withoutLink(): ProotConfig = when (this) {
        ProotConfig.NORMAL, ProotConfig.NO_SECCOMP -> ProotConfig.NO_LINK
        ProotConfig.NO_LINK -> ProotConfig.NO_LINK
    }

    private suspend fun runStep(
        number: Int,
        workspace: File,
        config: ProotConfig,
        timeoutSeconds: Int,
    ): ProotResult {
        if (number == 4) {
            // Two separate wget calls: plain HTTP and HTTPS (each gets half the step budget).
            val each = (timeoutSeconds / 2).coerceAtLeast(1)
            val httpResult = launcher.runSelfTestCommand(
                workspace,
                "wget -q -O /dev/null http://dl-cdn.alpinelinux.org/alpine/ ; echo http=${'$'}?",
                each,
                config,
            )
            val httpsResult = launcher.runSelfTestCommand(
                workspace,
                "wget -q -O /dev/null https://dl-cdn.alpinelinux.org/alpine/ ; echo https=${'$'}?",
                each,
                config,
            )
            val output = buildString {
                appendLine("http (${httpResult.exitCode}):")
                appendLine(httpResult.output.ifBlank { "(no output)" })
                appendLine("https (${httpsResult.exitCode}):")
                appendLine(httpsResult.output.ifBlank { "(no output)" })
            }
            val exit = if (httpResult.exitCode == 0 && httpsResult.exitCode == 0) 0 else 1
            return ProotResult(
                exitCode = exit,
                output = output,
                timedOut = httpResult.timedOut || httpsResult.timedOut,
                error = httpResult.error ?: httpsResult.error,
            )
        }
        return launcher.runSelfTestCommand(
            workspace,
            stepCommand(number),
            timeoutSeconds,
            config,
        )
    }

    private fun stepCommand(number: Int): String = when (number) {
        1 -> "echo knox-ok; id; uname -a; cat /etc/alpine-release; apk --version"
        2 -> "cd /tmp; touch p; echo touch=${'$'}?; chmod 600 p; echo chmod=${'$'}?; " +
            "chown 0:0 p; echo chown=${'$'}?; ln p q; echo link=${'$'}?; " +
            "mv q r; echo mv=${'$'}?; rm -f p r; echo rm=${'$'}?"
        3 -> "cat /etc/resolv.conf; echo ---repositories---; cat /etc/apk/repositories; " +
            "echo ---dirs---; ls -ld /var/cache/apk /etc/apk /etc/apk/keys /lib/apk/db"
        5 -> "apk update -v; echo apk=${'$'}?"
        6 -> "apk add --no-cache tree && tree --version; echo add=${'$'}?; apk del tree"
        else -> "echo step $number"
    }

    private fun stepTitle(number: Int): String = when (number) {
        1 -> "identity, Alpine and apk version"
        2 -> "file operations probe"
        3 -> "DNS, repositories and apk folders"
        4 -> "wget http and https"
        5 -> "apk update"
        6 -> "apk add/del tree"
        else -> "step $number"
    }

    private fun probePassed(result: ProotResult): Boolean {
        if (result.exitCode != 0) return false
        val found = PROBE_PATTERN.findAll(result.output)
            .map { it.groupValues[1] }
            .toSet()
        return found.containsAll(PROBE_OPERATIONS)
    }

    private fun extractApkVersion(output: String): String? {
        val line = output.lineSequence()
            .firstOrNull { it.contains("apk-tools", ignoreCase = true) }
            ?.trim()
        return line?.take(160)
    }

    private fun readRepositories(): String? =
        runCatching {
            File(rootfs, "etc/apk/repositories").takeIf { it.isFile }?.readText()
        }.getOrNull()

    private fun applyRepositories(rewriteHttp: Boolean, original: String?) {
        val file = File(rootfs, "etc/apk/repositories")
        if (rewriteHttp) {
            val text = original ?: DEFAULT_REPOSITORIES
            file.parentFile?.mkdirs()
            runCatching { file.writeText(text.replace("https://", "http://")) }
        } else {
            restoreRepositories(original)
        }
    }

    private fun restoreRepositories(original: String?) {
        if (original == null) return
        val file = File(rootfs, "etc/apk/repositories")
        file.parentFile?.mkdirs()
        runCatching { file.writeText(original) }
    }

    private fun buildDiagnostics(prootVersion: String): String {
        val sb = StringBuilder()
        sb.appendLine("Alpine diagnostics")
        sb.appendLine("==================")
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
        return sb.toString().take(MAX_REPORT)
    }

    private fun simpleReport(t: Throwable): String =
        (t.message ?: "Install failed") + "\n\n" + t.stackTraceToString().take(MAX_REPORT)

    private fun formatTime(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms))

    private fun appVersionCode(): Int = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }.getOrDefault(0)

    // ------------------------------------------------------------ download

    private fun detectArch(): String? = when {
        Build.SUPPORTED_ABIS.contains("arm64-v8a") -> "aarch64"
        Build.SUPPORTED_ABIS.contains("armeabi-v7a") -> "armv7"
        Build.SUPPORTED_ABIS.contains("x86_64") -> "x86_64"
        else -> null
    }

    private data class Release(val file: String, val sha256: String, val version: String)

    private fun fetchRelease(arch: String, channel: String): Release {
        val base = "https://dl-cdn.alpinelinux.org/alpine/$channel/releases/$arch"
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

    private suspend fun download(arch: String, channel: String, release: Release): File {
        val base = "https://dl-cdn.alpinelinux.org/alpine/$channel/releases/$arch"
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
        AlpineLayout.ensure(rootfs)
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

    private fun markerRelease(): String? =
        runCatching {
            marker.takeIf { it.exists() }
                ?.readLines()
                ?.firstOrNull { it.startsWith("release=") }
                ?.substringAfter("=")
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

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
        const val DEFAULT_RELEASE = "latest-stable"
        const val MAX_REPORT = 20_000
        const val STEP_OUTPUT_CAP = 3_000
        const val STEP_TIMEOUT_MS = 60_000L
        const val TOTAL_TIMEOUT_MS = 4 * 60_000L

        val PROBE_OPERATIONS = setOf("touch", "chmod", "chown", "link", "mv", "rm")
        val PROBE_PATTERN = Regex("""\b(touch|chmod|chown|link|mv|rm)=0\b""")

        const val DEFAULT_REPOSITORIES =
            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/main\n" +
                "https://dl-cdn.alpinelinux.org/alpine/latest-stable/community\n"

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
