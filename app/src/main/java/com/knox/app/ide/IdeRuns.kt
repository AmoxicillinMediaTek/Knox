package com.knox.app.ide

import android.content.Context
import androidx.compose.runtime.Immutable
import com.knox.app.data.db.RunConfigEntity
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.linux.AlpineManager
import com.knox.app.linux.AlpineState
import com.knox.app.linux.ProotLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID

@Immutable
data class RunEnvVar(val name: String, val value: String)

enum class IdeRunPhase { IDLE, RUNNING, FINISHED, STOPPED, TIMED_OUT, FAILED }

@Immutable
data class IdeRunUi(
    val projectKey: String,
    val configId: Long? = null,
    val configName: String = "",
    val phase: IdeRunPhase = IdeRunPhase.IDLE,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val exitCode: Int? = null,
    val output: String = "",
    val buildProblems: Map<String, List<IdeProblem>> = emptyMap(),
    val hint: String? = null,
    val errorMessage: String? = null,
    val errorDetails: String? = null,
) {
    val running: Boolean get() = phase == IdeRunPhase.RUNNING
}

object IdeRunConfig {
    val TIMEOUT_OPTIONS: List<Pair<Int, String>> = listOf(
        60 to "1 minute",
        300 to "5 minutes",
        600 to "10 minutes",
        1800 to "30 minutes",
        3600 to "60 minutes",
        0 to "No limit",
    )

    val TEMPLATES: List<Triple<String, String, String>> = listOf(
        Triple("shell-command", "Shell command", ""),
        Triple("shell-script", "Shell script", "sh \"\$KNOX_FILE\""),
        Triple("python-script", "Python script", "python3 \"\$KNOX_FILE\""),
        Triple("node-script", "Node.js script", "node \"\$KNOX_FILE\""),
        Triple("make-target", "Make target", "make"),
    )

    private val envName = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    fun isValidEnvName(name: String): Boolean = envName.matches(name.trim())

    fun decodeEnv(raw: String?): List<RunEnvVar> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(RunEnvVar(item.optString("name"), item.optString("value")))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeEnv(values: List<RunEnvVar>): String {
        val array = JSONArray()
        values.forEach { value ->
            array.put(
                org.json.JSONObject()
                    .put("name", value.name)
                    .put("value", value.value),
            )
        }
        return array.toString()
    }

    private fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    /**
     * Full guest script: guard, exported variables, cd guard, then the user
     * command. Only project variables are exported; no app data or API keys.
     */
    fun buildScript(
        config: RunConfigEntity,
        projectRoot: File,
        openFilePath: String?,
    ): Result<String> {
        val workingDir = ProjectFiles.normalizeRelative(
            projectRoot,
            config.workingDir.ifBlank { "." },
            allowEmpty = true,
        ) ?: return Result.failure(IllegalArgumentException("Working directory must stay inside the project"))
        val exports = buildList {
            IdeRunConfig.decodeEnv(config.envJson).forEach { variable ->
                val name = variable.name.trim()
                if (!isValidEnvName(name)) return@forEach
                add("export $name=${shellSingleQuote(variable.value.take(4096).replace("\u0000", ""))}")
            }
            val file = openFilePath?.replace('\\', '/')?.trim().orEmpty()
            val dir = if (file.isBlank()) "" else file.substringBeforeLast('/', "")
            add("export KNOX_FILE=${shellSingleQuote(file)}")
            add("export KNOX_FILE_DIR=${shellSingleQuote(dir)}")
            add("export KNOX_PROJECT=/workspace")
        }
        val body = buildString {
            appendLine(". /etc/knox-guard.sh")
            exports.forEach { appendLine(it) }
            append("cd -- ")
            append(shellSingleQuote(workingDir.ifEmpty { "." }))
            appendLine(" || exit 1")
            appendLine(config.command)
        }
        return Result.success(body)
    }
}

/**
 * Runs IDE configurations inside Alpine through the proot launcher. App-level:
 * a run continues when the IDE page is left and keeps one in-memory output per
 * project. One run at a time per project, with its own Mutex (the AI bash tool
 * has a separate lifecycle and is not blocked).
 */
class IdeRunManager(
    context: Context,
    private val appScope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val alpineManager: AlpineManager,
    private val prootLauncher: ProotLauncher,
) {
    private val appContext = context.applicationContext
    private val _states = kotlinx.coroutines.flow.MutableStateFlow<Map<String, IdeRunUi>>(emptyMap())
    val states: kotlinx.coroutines.flow.StateFlow<Map<String, IdeRunUi>> = _states

    private val jobs = HashMap<String, Job>()
    private val mutexes = HashMap<String, Mutex>()

    fun state(projectKey: String): IdeRunUi? = _states.value[projectKey]

    /** Returns false when a run is already active for this project. */
    fun start(
        projectKey: String,
        config: RunConfigEntity,
        projectRoot: File,
        openFilePath: String?,
        onFinished: ((IdeRunUi) -> Unit)? = null,
    ): Boolean {
        val mutex = synchronized(mutexes) { mutexes.getOrPut(projectKey) { Mutex() } }
        if (!mutex.tryLock()) return false
        val script = IdeRunConfig.buildScript(config, projectRoot, openFilePath)
        if (script.isFailure) {
            mutex.unlock()
            update(projectKey) {
                IdeRunUi(
                    projectKey = projectKey,
                    configId = config.id,
                    configName = config.name,
                    phase = IdeRunPhase.FAILED,
                    errorMessage = script.exceptionOrNull()?.message ?: "Invalid run configuration",
                    errorDetails = script.exceptionOrNull()?.toString(),
                )
            }
            return false
        }
        val body = script.getOrThrow()
        val stateAtStart = IdeRunUi(
            projectKey = projectKey,
            configId = config.id,
            configName = config.name,
            phase = IdeRunPhase.RUNNING,
            startedAt = System.currentTimeMillis(),
        )
        update(projectKey) { stateAtStart }
        val job = appScope.launch(Dispatchers.IO) {
            var finalState = stateAtStart
            try {
                if (alpineManager.state.value !is AlpineState.Ready) {
                    finalState = stateAtStart.copy(
                        phase = IdeRunPhase.FAILED,
                        finishedAt = System.currentTimeMillis(),
                        errorMessage = "Alpine Linux is not installed.",
                        errorDetails = "Download it in Settings > Linux (Alpine) to run commands.",
                    )
                    return@launch
                }
                val configProot = alpineManager.prootConfig()
                val timeoutSeconds = if (config.timeoutSeconds <= 0) NO_LIMIT_SECONDS
                else config.timeoutSeconds.coerceIn(1, NO_LIMIT_SECONDS)
                var lastPush = 0L
                var latest = ""
                val result = prootLauncher.runIdeScript(
                    workspace = projectRoot,
                    scriptBody = body,
                    timeoutSeconds = timeoutSeconds,
                    config = configProot,
                    onOutput = { full ->
                        latest = capOutput(stripAnsi(full))
                        val now = System.currentTimeMillis()
                        if (now - lastPush >= 100L) {
                            lastPush = now
                            update(projectKey) { it.copy(output = latest) }
                        }
                    },
                )
                val output = capOutput(stripAnsi(result.output.ifBlank { latest }))
                val phase = when {
                    result.timedOut -> IdeRunPhase.TIMED_OUT
                    else -> IdeRunPhase.FINISHED
                }
                val problems = if (config.parseProblems && output.isNotBlank()) {
                    withContext(Dispatchers.Default) {
                        IdeDiagnostics.parseBuildOutput(output, projectRoot)
                    }
                } else {
                    emptyMap()
                }
                val hint = if (result.exitCode == 127 && output.contains("not found", true)) {
                    "Command not found. Install it with apk, for example: apk add python3."
                } else {
                    null
                }
                finalState = stateAtStart.copy(
                    phase = phase,
                    finishedAt = System.currentTimeMillis(),
                    exitCode = result.exitCode,
                    output = output,
                    buildProblems = problems,
                    hint = hint,
                    errorMessage = result.error,
                )
            } catch (ce: CancellationException) {
                finalState = stateAtStart.copy(
                    phase = IdeRunPhase.STOPPED,
                    finishedAt = System.currentTimeMillis(),
                    output = state(projectKey)?.output.orEmpty(),
                )
                throw ce
            } catch (t: Throwable) {
                finalState = stateAtStart.copy(
                    phase = IdeRunPhase.FAILED,
                    finishedAt = System.currentTimeMillis(),
                    errorMessage = t.message ?: t.javaClass.simpleName,
                    errorDetails = t.toString(),
                )
            } finally {
                update(projectKey) { finalState }
                synchronized(jobs) { jobs.remove(projectKey) }
                runCatching { mutex.unlock() }
                runCatching { onFinished?.invoke(finalState) }
            }
        }
        synchronized(jobs) { jobs[projectKey] = job }
        return true
    }

    fun stop(projectKey: String) {
        val job = synchronized(jobs) { jobs[projectKey] }
        job?.cancel()
        update(projectKey) {
            if (it.phase == IdeRunPhase.RUNNING) {
                it.copy(phase = IdeRunPhase.STOPPED, finishedAt = System.currentTimeMillis())
            } else {
                it
            }
        }
    }

    fun stopAllForChat(chatId: Long) = stop("chat:$chatId")

    fun stopAllChatRuns() {
        synchronized(jobs) {
            jobs.keys.filter { it.startsWith("chat:") }.forEach { key -> jobs[key]?.cancel() }
        }
        _states.value = _states.value.filterKeys { !it.startsWith("chat:") }
    }

    fun clearOutput(projectKey: String) {
        update(projectKey) { it.copy(output = "") }
    }

    fun clear(projectKey: String) {
        _states.value = _states.value - projectKey
    }

    private fun update(projectKey: String, transform: (IdeRunUi) -> IdeRunUi) {
        _states.value = _states.value.toMutableMap().apply {
            put(projectKey, transform(get(projectKey) ?: IdeRunUi(projectKey = projectKey)))
        }
    }

    private fun stripAnsi(value: String): String =
        value.replace(ANSI, "")

    private fun capOutput(value: String): String {
        if (value.length <= MAX_OUTPUT_CHARS) return value
        val marker = "[earlier output truncated]\n"
        return marker + value.takeLast(MAX_OUTPUT_CHARS - marker.length)
    }

    private companion object {
        const val MAX_OUTPUT_CHARS = 2 * 1024 * 1024
        const val NO_LIMIT_SECONDS = 7 * 24 * 3600
        val ANSI = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")
    }
}