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

/** Alpine release with apk-tools 2, the one that works inside proot on most devices. */
const val ALPINE_RECOMMENDED_RELEASE = "v3.22"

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
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private var chosenRelease = ALPINE_RECOMMENDED_RELEASE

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
            chosenRelease = runCatching { settingsRepository.getAlpineRelease() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: ALPINE_RECOMMENDED_RELEASE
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
    fun install(release: String = ALPINE_RECOMMENDED_RELEASE) {
        if (installJob?.isActive == true) return
        installJob = scope.launch { installOrCheck(release) }
    }

    fun reinstall(release: String? = null) {
        val target = release ?: markerRelease() ?: chosenRelease
        delete()
        install(target)
    }

    /** The release recorded in the install marker, or null when not installed. */
    fun installedRelease(): String? = markerRelease()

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
            chosenRelease = release
            runCatching { settingsRepository.setAlpineRelease(release) }
            val fresh = !rootfs.exists()
            if (fresh) {
                downloadAndExtract(release)
            }
            AlpineLayout.ensure(rootfs)
            val effectiveRelease = if (fresh) {
                release
            } else {
                markerRelease() ?: releaseFromRootfs() ?: release
            }
            runChecksAndFinish(effectiveRelease)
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

        // The install-time smoke test chooses the proot configuration. The
        // self-test never tries other configs; it only checks apk with this one.
        val saved = ProotConfig.fromSaved(
            runCatching { settingsRepository.getAlpineProotConfig() }.getOrDefault(ProotConfig.NORMAL.name),
        )
        val attempts = mutableListOf<Pair<ProotConfig, ProotResult>>()
        val chosen = listOf(saved, ProotConfig.NORMAL, ProotConfig.NO_LINK)
            .distinct()
            .firstOrNull { config ->
                val result = launcher.smokeTest(config)
                attempts += config to result
                result.exitCode == 0 && result.output.contains("knox-ok")
            }
        if (chosen == null) {
            val detail = buildString {
                appendLine(buildDiagnostics(versionResult.output))
                appendLine()
                appendLine("Smoke test attempts:")
                attempts.forEach { (config, result) ->
                    appendLine("${config.name}: exit=${result.exitCode}")
                    appendLine(result.output.take(STEP_OUTPUT_CAP).ifBlank { "(no output)" })
                }
            }
            _state.value = AlpineState.Error("proot cannot run inside the Alpine rootfs", detail.take(MAX_REPORT))
            return
        }
        runCatching { settingsRepository.setAlpineProotConfig(chosen.name) }

        val arch = detectArch() ?: "?"
        val version = readAlpineVersion() ?: "latest"
        marker.writeText("version=$version\narch=$arch\nrelease=$release\n")
        _state.value = AlpineState.Ready(version, arch)

        // Successful install: leave the state Ready and diagnose apk separately.
        runSelfTestInternal()
    }

    // ------------------------------------------------------------ self-test

    private data class Rung(
        val name: String,
        val config: ProotConfig,
        val rewriteHttp: Boolean,
        val shim: Boolean,
        val steps: List<Int>,
    )

    private data class StepVerdict(val passed: Boolean, val reason: String? = null)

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
            shim = previous.shim,
        )
        runCatching { settingsRepository.setAlpineSelfTest(_selfTest.value) }

        val release = markerRelease() ?: releaseFromRootfs() ?: ALPINE_RECOMMENDED_RELEASE
        val arch = detectArch()
        val originalRepositories = readRepositories()
        val savedConfig = ProotConfig.fromSaved(
            runCatching { settingsRepository.getAlpineProotConfig() }.getOrDefault(ProotConfig.NORMAL.name),
        )
        val workspace = File(appContext.cacheDir, "selftest-ws").apply { deleteRecursively(); mkdirs() }
        val shimFile = File(rootfs, "usr/local/bin/apk")
        val shimBackup = File(appContext.cacheDir, "apk-shim.bak")

        // Move an existing shim out of PATH so R1/R2 test the real apk. R3 can
        // restore this copy without a download.
        val hadShim = shimFile.isFile
        if (hadShim) {
            shimBackup.delete()
            shimFile.parentFile?.mkdirs()
            runCatching { shimFile.copyTo(shimBackup, overwrite = true) }
            runCatching { shimFile.delete() }
        }

        var apkVersion = previous.apkVersion
        val preflight = if (rootfs.exists()) {
            launcher.runSelfTestCommand(workspace, "apk --version", 20, savedConfig)
        } else {
            ProotResult(1, "", false)
        }
        apkVersion = extractApkVersion(preflight.output) ?: apkVersion

        val report = StringBuilder()
        report.appendLine("Alpine package manager self-test")
        report.appendLine("================================")
        report.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        report.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        report.appendLine("Alpine arch: ${arch ?: "unsupported"}")
        report.appendLine("SDK_INT: ${Build.VERSION.SDK_INT}")
        report.appendLine("Alpine release: $release")
        report.appendLine("apk-tools version: ${apkVersion.ifBlank { "unknown" }}")
        report.appendLine("Saved proot config: ${savedConfig.name}")
        report.appendLine("Started: ${formatTime(startedAt)}")
        report.appendLine()

        var passing: Rung? = null
        try {
            val rungs = buildRungs(savedConfig, release, apkVersion)
            for (rung in rungs) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() >= deadline) {
                    report.appendLine("Stopped: total self-test timeout reached.")
                    break
                }
                if (rung.shim) {
                    val error = installApkShim(arch, shimBackup)
                    if (error != null) {
                        report.appendLine("--- ${rung.name}: skipped (apk-2 shim unavailable: $error) ---")
                        report.appendLine()
                        continue
                    }
                }
                applyRepositories(rung.rewriteHttp, originalRepositories)
                report.appendLine(
                    "--- ${rung.name}: proot=${rung.config.name}, " +
                        "repositories=${if (rung.rewriteHttp) "http" else "original"}, " +
                        "steps=${rung.steps.joinToString(",")}" +
                        (if (rung.shim) ", apk=v2 compatibility shim" else "") + " ---",
                )

                val stepPass = mutableMapOf<Int, Boolean>()
                var step1Reason: String? = null
                var step2Reason: String? = null

                for (number in rung.steps) {
                    currentCoroutineContext().ensureActive()
                    if (number == 5 && !(stepPass[1] == true && stepPass[2] == true)) {
                        val reason = step1Reason ?: step2Reason ?: "prerequisite step failed"
                        report.appendLine("step 5 (apk update): skipped: proot configuration unusable ($reason)")
                        report.appendLine()
                        stepPass[5] = false
                        continue
                    }
                    if (number == 6 && stepPass[5] != true) {
                        report.appendLine("step 6 (apk add/del tree): skipped: apk update did not pass")
                        report.appendLine()
                        stepPass[6] = false
                        continue
                    }
                    val remainingMs = deadline - System.currentTimeMillis()
                    if (remainingMs <= 0) {
                        report.appendLine("Step $number skipped: total self-test timeout reached.")
                        stepPass[number] = false
                        break
                    }
                    val timeout = minOf(STEP_TIMEOUT_MS / 1000.0, remainingMs / 1000.0).toInt().coerceAtLeast(1)
                    val result = runStep(number, workspace, rung.config, timeout)
                    val verdict = judgeStep(number, result)
                    stepPass[number] = verdict.passed
                    if (number == 1 && !verdict.passed) step1Reason = verdict.reason
                    if (number == 2 && !verdict.passed) step2Reason = verdict.reason
                    report.appendLine(
                        "step $number (${stepTitle(number)}): " +
                            if (verdict.passed) "PASS" else "FAIL (${verdict.reason ?: "unknown"})",
                    )
                    report.appendLine(result.output.take(STEP_OUTPUT_CAP).ifBlank { "(no output)" })
                    report.appendLine()

                    when (number) {
                        1 -> apkVersion = extractApkVersion(result.output) ?: apkVersion
                        5 -> if (!verdict.passed) {
                            runStep5Diagnostics(report, workspace, rung.config, release, arch, deadline)
                        }
                    }
                }

                val required = if (rung.shim) listOf(1, 2, 5, 6) else listOf(1, 2, 5)
                val passed = required.all { stepPass[it] == true }
                if (passed) {
                    passing = rung
                    report.appendLine("Result: ${rung.name} passed (steps ${required.joinToString(", ")}).")
                    break
                }
                report.appendLine("Result: ${rung.name} failed.")
                report.appendLine()
                if (rung.shim) runCatching { shimFile.delete() }
            }
        } catch (ce: CancellationException) {
            if (hadShim) restoreShim(shimBackup, shimFile)
            throw ce
        } catch (t: Throwable) {
            report.appendLine()
            report.appendLine("Self-test stopped early: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            if (passing?.rewriteHttp != true) restoreRepositories(originalRepositories)
            runCatching { workspace.deleteRecursively() }
        }

        if (passing?.shim == true) {
            if (!shimFile.isFile) restoreShim(shimBackup, shimFile)
        } else {
            runCatching { shimFile.delete() }
        }
        runCatching { shimBackup.delete() }

        if (passing != null) {
            runCatching { settingsRepository.setAlpineProotConfig(passing.config.name) }
            report.appendLine()
            report.appendLine("Saved proot config: ${passing.config.name}")
            if (passing.shim) {
                report.appendLine("apk mode: apk (v2 compatibility shim)")
            }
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
            rung = passing?.let { if (it.shim) "R3 apk2-shim" else it.name },
            timestampMs = System.currentTimeMillis(),
            report = report.toString().take(MAX_REPORT),
            versionCode = appVersionCode(),
            apkVersion = apkVersion,
            shim = passing?.shim == true,
        )
        _selfTest.value = result
        runCatching { settingsRepository.setAlpineSelfTest(result) }
    }

    private fun buildRungs(saved: ProotConfig, release: String, apkVersion: String): List<Rung> {
        val major = Regex("""apk-tools\s+(\d+)""").find(apkVersion)?.groupValues?.get(1)?.toIntOrNull()
        val shimNeeded = release != ALPINE_RECOMMENDED_RELEASE || (major ?: 0) >= 3
        return buildList {
            add(Rung("R1", saved, rewriteHttp = false, shim = false, steps = listOf(1, 2, 3, 4, 5, 6)))
            add(Rung("R2", saved, rewriteHttp = true, shim = false, steps = listOf(1, 2, 5)))
            if (shimNeeded) {
                add(Rung("R3 (apk-2 shim)", saved, rewriteHttp = false, shim = true, steps = listOf(1, 2, 5, 6)))
            }
        }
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
                "wget -q -T 20 -O /dev/null http://dl-cdn.alpinelinux.org/alpine/ ; echo http=${'$'}?",
                each,
                config,
            )
            val httpsResult = launcher.runSelfTestCommand(
                workspace,
                "wget -q -T 20 -O /dev/null https://dl-cdn.alpinelinux.org/alpine/ ; echo https=${'$'}?",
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
        1 -> "echo knox-ok; echo shell=ok; id; uname -a; echo alpine=$(cat /etc/alpine-release); " +
            "apk --version; echo step1_apk=${'$'}?"
        2 -> "cd /tmp || { echo cd=FAILED; exit 97; }; rm -f p q r; touch p; echo touch=${'$'}?; " +
            "chmod 600 p; echo chmod=${'$'}?; chown 0:0 p; echo chown=${'$'}?; " +
            "ln p q; echo link=${'$'}?; mv q r; echo mv=${'$'}?; rm -f p r; echo rm=${'$'}?"
        3 -> "cat /etc/resolv.conf; echo ---repositories---; cat /etc/apk/repositories; " +
            "echo ---dirs---; ls -ld /var/cache/apk /etc/apk /etc/apk/keys /lib/apk/db"
        5 -> "apk update -vv; echo apk=${'$'}?"
        6 -> "apk add --no-cache tree && tree --version; echo add=${'$'}?; apk del tree; echo del=${'$'}?"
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

    private fun judgeStep(number: Int, result: ProotResult): StepVerdict = when (number) {
        1 -> {
            val problems = mutableListOf<String>()
            if (!result.output.contains("knox-ok")) problems += "knox-ok missing"
            if (!result.output.contains("shell=ok")) problems += "shell not usable"
            val alpine = Regex("""(?m)^alpine=(.+)$""").find(result.output)
                ?.groupValues?.get(1)?.trim()
            if (alpine.isNullOrBlank()) problems += "Alpine release missing"
            if (!result.output.contains("step1_apk=0")) problems += "apk --version failed"
            if (result.timedOut) problems += "timeout"
            StepVerdict(problems.isEmpty(), problems.takeIf { it.isNotEmpty() }?.joinToString(", "))
        }

        2 -> {
            if (result.output.contains("cd=FAILED")) {
                StepVerdict(false, "cd /tmp failed")
            } else {
                val values = PROBE_PATTERN.findAll(result.output)
                    .associate { it.groupValues[1] to it.groupValues[2].toInt() }
                val problems = mutableListOf<String>()
                for (operation in PROBE_OPERATIONS) {
                    val value = values[operation]
                    if (value == null) {
                        problems += "$operation missing"
                    } else if (value != 0) {
                        problems += "$operation=$value"
                    }
                }
                if (result.timedOut) problems += "timeout"
                StepVerdict(problems.isEmpty(), problems.takeIf { it.isNotEmpty() }?.joinToString(", "))
            }
        }

        4 -> {
            val problems = mutableListOf<String>()
            if (!result.output.contains("http=0")) problems += "http failed"
            if (!result.output.contains("https=0")) problems += "https failed"
            if (result.timedOut) problems += "timeout"
            StepVerdict(problems.isEmpty(), problems.takeIf { it.isNotEmpty() }?.joinToString(", "))
        }

        5 -> {
            val code = Regex("""\bapk=(\d+)\b""").find(result.output)?.groupValues?.get(1)
            when {
                result.timedOut -> StepVerdict(false, "timeout")
                code == null -> StepVerdict(false, "no apk result")
                code == "0" -> StepVerdict(true)
                else -> StepVerdict(false, "apk=$code")
            }
        }

        6 -> {
            val code = Regex("""\badd=(\d+)\b""").find(result.output)?.groupValues?.get(1)
            when {
                result.timedOut -> StepVerdict(false, "timeout")
                code == null -> StepVerdict(false, "no add result")
                code == "0" -> StepVerdict(true)
                else -> StepVerdict(false, "add=$code")
            }
        }

        else -> StepVerdict(true)
    }

    private suspend fun runStep5Diagnostics(
        report: StringBuilder,
        workspace: File,
        config: ProotConfig,
        release: String,
        arch: String?,
        deadline: Long,
    ) {
        val remainingMs = deadline - System.currentTimeMillis()
        if (remainingMs <= 0) {
            report.appendLine("step 5 diagnostics skipped: total self-test timeout reached.")
            report.appendLine()
            return
        }
        val timeout = minOf(30_000L, remainingMs).div(1000).toInt().coerceAtLeast(1)

        report.appendLine("step 5 diagnostics (cache folders):")
        val folders = launcher.runSelfTestCommand(
            workspace,
            "ls -la /var/cache/apk /etc/apk/cache 2>&1; " +
                "touch /var/cache/apk/x && echo cache_write=ok; rm -f /var/cache/apk/x",
            timeout,
            config,
        )
        report.appendLine(folders.output.take(STEP_OUTPUT_CAP).ifBlank { "(no output)" })
        report.appendLine()

        if (arch == null) {
            report.appendLine("step 5 diagnostics (busybox index download): unsupported ABI")
            report.appendLine()
            return
        }
        val remainingAfterFolders = deadline - System.currentTimeMillis()
        if (remainingAfterFolders <= 0) {
            report.appendLine("step 5 diagnostics (busybox index download): skipped, total self-test timeout reached.")
            report.appendLine()
            return
        }
        val downloadTimeout = minOf(20_000L, remainingAfterFolders).div(1000).toInt().coerceAtLeast(1)
        val url = "http://dl-cdn.alpinelinux.org/alpine/$release/main/$arch/APKINDEX.tar.gz"
        report.appendLine("step 5 diagnostics (busybox index download):")
        val wget = launcher.runSelfTestCommand(
            workspace,
            "wget -q -T 20 -O /tmp/idx.tar.gz $url; echo wget_index=${'$'}?; ls -l /tmp/idx.tar.gz",
            downloadTimeout,
            config,
        )
        report.appendLine(wget.output.take(STEP_OUTPUT_CAP).ifBlank { "(no output)" })
        report.appendLine()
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

    private fun restoreShim(backup: File, destination: File) {
        if (!backup.isFile) return
        destination.parentFile?.mkdirs()
        runCatching {
            backup.copyTo(destination, overwrite = true)
            Os.chmod(destination.absolutePath, 0x1ED) // 0755
        }
    }

    private suspend fun installApkShim(arch: String?, backup: File): String? {
        if (arch == null) return "unsupported ABI"
        val destination = File(rootfs, "usr/local/bin/apk")
        if (backup.isFile) {
            return try {
                destination.parentFile?.mkdirs()
                backup.copyTo(destination, overwrite = true)
                Os.chmod(destination.absolutePath, 0x1ED) // 0755
                null
            } catch (t: Throwable) {
                "could not restore the saved shim: ${t.message}"
            }
        }
        return try {
            val version = fetchApkToolsStaticVersion(arch)
            val url = "https://dl-cdn.alpinelinux.org/alpine/$ALPINE_RECOMMENDED_RELEASE/main/$arch/" +
                "apk-tools-static-$version.apk"
            extractApkStatic(downloadBytes(url), destination)
            null
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            t.message ?: t.javaClass.simpleName
        }
    }

    private suspend fun fetchApkToolsStaticVersion(arch: String): String {
        val url = "https://dl-cdn.alpinelinux.org/alpine/$ALPINE_RECOMMENDED_RELEASE/main/$arch/APKINDEX.tar.gz"
        val text = readGzipTarEntry(downloadBytes(url), "APKINDEX")
            ?: throw IOException("APKINDEX is missing from $url")
        var inPackage = false
        for (line in text.lineSequence()) {
            val value = line.trim()
            when {
                value.startsWith("P:") -> inPackage = value == "P:apk-tools-static"
                inPackage && value.startsWith("V:") -> return value.substringAfter("V:").trim()
            }
        }
        throw IOException("apk-tools-static is not in the v3.22 index")
    }

    private fun extractApkStatic(apk: ByteArray, destination: File) {
        var found = false
        GzipCompressorInputStream(apk.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.name == "sbin/apk.static" && entry.isFile) {
                        destination.parentFile?.mkdirs()
                        destination.outputStream().use { output -> tar.copyTo(output) }
                        found = true
                        break
                    }
                }
            }
        }
        if (!found) throw IOException("sbin/apk.static is missing from apk-tools-static")
        Os.chmod(destination.absolutePath, 0x1ED) // 0755
    }

    private fun readGzipTarEntry(archive: ByteArray, name: String): String? {
        GzipCompressorInputStream(archive.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.name == name) return tar.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        return null
    }

    private suspend fun downloadBytes(url: String): ByteArray {
        val call = http.newCall(Request.Builder().url(url).build())
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
                return response.body?.bytes() ?: throw IOException("Empty response for $url")
            }
        } finally {
            cancellation?.dispose()
        }
    }

    private fun releaseFromRootfs(): String? = runCatching {
        File(rootfs, "etc/alpine-release").readText().trim()
    }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?.split('.')
        ?.take(2)
        ?.joinToString(".")
        ?.let { "v$it" }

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
        const val MAX_REPORT = 20_000
        const val STEP_OUTPUT_CAP = 3_000
        const val STEP_TIMEOUT_MS = 60_000L
        const val TOTAL_TIMEOUT_MS = 4 * 60_000L

        val PROBE_OPERATIONS = setOf("touch", "chmod", "chown", "link", "mv", "rm")
        val PROBE_PATTERN = Regex("""\b(touch|chmod|chown|link|mv|rm)=(\d+)\b""")

        val DEFAULT_REPOSITORIES =
            "https://dl-cdn.alpinelinux.org/alpine/$ALPINE_RECOMMENDED_RELEASE/main\n" +
                "https://dl-cdn.alpinelinux.org/alpine/$ALPINE_RECOMMENDED_RELEASE/community\n"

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
