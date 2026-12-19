package com.knox.app.data.local

import android.content.Context
import android.os.Build
import android.util.Log
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.prefs.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

sealed interface EngineState {
    data object Stopped : EngineState
    data class Starting(val modelId: String, val modelName: String) : EngineState
    data class Running(
        val modelId: String,
        val modelName: String,
        val port: Int,
        val actualCtx: Long?,
        val supportsTools: Boolean?,
    ) : EngineState
    data class Error(val message: String, val report: String) : EngineState
}

data class LocalEndpoint(val baseUrl: String, val apiKey: String)

data class MemoryWarning(
    val modelName: String,
    val neededBytes: Long,
    val availableBytes: Long,
)

class LlamaException(message: String, val report: String = "") : Exception(message)

/**
 * Owns the single llama-server child process. One server and one model at a
 * time; every call that starts or stops the engine goes through [mutex].
 */
class LlamaServerManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
    private val json: Json = KnoxJson,
) {

    private val mutex = Mutex()
    private val controlClient = client.newBuilder()
        .callTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val log = ArrayDeque<String>()
    private val random = SecureRandom()

    private var process: Process? = null
    private var endpoint: LocalEndpoint? = null
    private var currentModelId: String? = null
    private var currentModelName: String = ""
    private var currentPort: Int = 0
    private var actualCtx: Long? = null
    private var supportsTools: Boolean? = null
    private var lastUsedAt = 0L
    private val inFlightRequests = AtomicInteger(0)
    private var stopping = false
    private var exitCode: Int? = null
    private var lastArgv: List<String> = emptyList()
    private var lastEnvNames: List<String> = emptyList()
    private var sessionKey: String? = null
    private var currentBinary: File? = null
    private var verifiedBinaries = mutableSetOf<String>()
    private var versionOutput = ""

    private val _state = MutableStateFlow<EngineState>(EngineState.Stopped)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    val engineVersion: String? get() = LocalSupport.engineVersion(context)
    val supported: Boolean get() = LocalSupport.supported(context)

    init {
        scope.launch {
            while (true) {
                delay(IDLE_CHECK_MS)
                runCatching { idleCheck() }
            }
        }
    }

    /** Warn before a model that likely does not fit in the free memory. */
    fun memoryWarning(model: LocalModelEntity): MemoryWarning? {
        val free = LocalSupport.freeMemoryBytes(context)
        if (free <= 0L) return null
        val kv = estimateKvBytes(model)
        val needed = model.sizeBytes + kv
        val budget = (free * 0.8).toLong()
        if (needed <= budget) return null
        return MemoryWarning(model.displayName, needed, free)
    }

    fun isRunningModel(modelId: String): Boolean =
        process?.isAlive == true && currentModelId == modelId

    suspend fun ensureRunning(model: LocalModelEntity): LocalEndpoint = withContext(Dispatchers.IO) {
        mutex.withLock {
            lastUsedAt = System.currentTimeMillis()
            val existing = endpoint
            if (existing != null && currentModelId == model.id && process?.isAlive == true) {
                return@withLock existing
            }
            stopLocked(silent = true)
            startLocked(model)
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        mutex.withLock { stopLocked(silent = false) }
    }

    fun stopAsync() {
        scope.launch { runCatching { stop() } }
    }

    /** The system is short on memory; unload an idle model instead of being killed. */
    fun onTrimMemory(level: Int) {
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) return
        if (process?.isAlive != true) return
        if (_state.value is EngineState.Starting) return
        if (hasRequestsInFlight) return
        val idleMs = System.currentTimeMillis() - lastUsedAt
        if (idleMs >= 60_000L) stopAsync()
    }

    /**
     * Marks a request as running. While a request is in flight the engine is
     * never unloaded, so a short extra request (for example the chat title)
     * cannot be cut off by the idle timer.
     */
    fun beginRequest() {
        inFlightRequests.incrementAndGet()
        lastUsedAt = System.currentTimeMillis()
    }

    fun endRequest() {
        inFlightRequests.updateAndGet { current -> if (current > 0) current - 1 else 0 }
    }

    val hasRequestsInFlight: Boolean get() = inFlightRequests.get() > 0

    fun lastLogTail(maxLines: Int = 200): String = synchronized(log) {
        log.toList().takeLast(maxLines).joinToString("\n")
    }

    fun diagnostics(model: LocalModelEntity? = null): String {
        val engine = engineVersion ?: "unknown"
        val binary = currentBinary ?: LocalSupport.baselineBinary(context)
        val binaryName = binary.name
        val binaryExists = binary.isFile
        val binarySize = binary.length()
        val binaryExecutable = binary.canExecute()
        val dotprod = LocalSupport.dotprodBinary(context)
        val abi = Build.SUPPORTED_ABIS.joinToString(", ")
        val stateText = when (val value = _state.value) {
            is EngineState.Stopped -> "Stopped"
            is EngineState.Starting -> "Starting ${value.modelName}"
            is EngineState.Running ->
                "Running ${value.modelName} on port ${value.port} (ctx ${value.actualCtx ?: "unknown"})"

            is EngineState.Error -> "Error: ${value.message}"
        }
        val builder = StringBuilder()
        builder.appendLine("Knox local engine report")
        builder.appendLine("Engine: llama.cpp $engine")
        builder.appendLine("State: $stateText")
        builder.appendLine("Binary: $binaryName")
        builder.appendLine("Binary exists: $binaryExists")
        builder.appendLine("Binary size: $binarySize bytes")
        builder.appendLine("Binary executable: $binaryExecutable")
        builder.appendLine("Binary path: ${binary.absolutePath}")
        builder.appendLine("Dotprod binary: ${dotprod.name} (${if (dotprod.isFile) dotprod.length() else 0} bytes)")
        builder.appendLine("Dotprod CPU: ${LocalSupport.hasDotprodCpu()}")
        builder.appendLine("ABIs: $abi")
        builder.appendLine("SDK_INT: ${Build.VERSION.SDK_INT}")
        builder.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        builder.appendLine("os.version: ${System.getProperty("os.version").orEmpty()}")
        builder.appendLine("CPU features: ${LocalSupport.cpuFeatures() ?: "(unavailable)"}")
        builder.appendLine("Cores: ${Runtime.getRuntime().availableProcessors()}")
        builder.appendLine("Command: ${lastArgv.joinToString(" ").ifBlank { "(not started)" }}")
        builder.appendLine("Environment names: ${lastEnvNames.joinToString(", ").ifBlank { "(none)" }}")
        builder.appendLine("Exit code: ${exitCode ?: "(still running)"}")
        builder.appendLine("--version output: ${versionOutput.ifBlank { "(not run)" }.take(4_000)}")
        if (model != null) {
            builder.appendLine(
                "Model: ${model.displayName} (${model.architecture.ifBlank { "unknown" }}, " +
                    "${model.quantization}, ${model.sizeBytes} bytes)",
            )
        }
        builder.appendLine("Last log lines:")
        builder.append(lastLogTail(200))
        return builder.toString().take(20_000)
    }

    private suspend fun startLocked(model: LocalModelEntity): LocalEndpoint {
        if (!LocalSupport.hasArm64()) {
            throw fail("Local models need a 64-bit ARM device.")
        }
        val baseline = LocalSupport.baselineBinary(context)
        if (!baseline.isFile || baseline.length() <= 0L) {
            throw fail("The llama.cpp engine is missing from this build.")
        }

        val dotprodFailed = settingsRepository.settings.first().dotprodFailed
        val useDotprod = !dotprodFailed && LocalSupport.hasDotprodCpu() &&
            LocalSupport.dotprodBinary(context).isFile
        val binary = if (useDotprod) LocalSupport.dotprodBinary(context) else baseline
        currentBinary = binary

        if (!binary.exists()) {
            throw fail("The llama.cpp engine is missing from this build.")
        }
        if (!binary.canExecute()) {
            throw fail("The llama.cpp engine can't be executed on this device.")
        }

        if (binary.absolutePath !in verifiedBinaries) {
            val result = runVersionCheck(binary)
            if (result != null) {
                if (useDotprod) {
                    settingsRepository.setDotprodFailed(true)
                    currentBinary = baseline
                    val baselineResult = runVersionCheck(baseline)
                    if (baselineResult != null) throw fail(baselineResult)
                } else {
                    throw fail(result)
                }
            }
        }

        val activeBinary = currentBinary ?: baseline
        val modelFile = File(context.filesDir, "llama/models/${model.id}.gguf")
        if (!modelFile.isFile) {
            throw fail("The model file is missing.")
        }

        val home = File(context.filesDir, "llama").apply { mkdirs() }
        val cache = File(home, "cache").apply { mkdirs() }
        val tmp = File(context.cacheDir, "llama-tmp").apply { mkdirs() }
        val port = freePort()
        val key = randomKey()
        val threads = settingsRepository.settings.first().llamaThreads
            .takeIf { it > 0 }
            ?: Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val ctx = model.nCtx.coerceAtLeast(512)

        val argv = mutableListOf(
            activeBinary.absolutePath,
            "-m", modelFile.absolutePath,
            "--host", "127.0.0.1",
            "--port", port.toString(),
            "-c", ctx.toString(),
            "-t", threads.toString(),
            "-np", "1",
            "--jinja",
            "--reasoning-format",
            "deepseek",
            "--no-webui",
        )
        if (!model.hasChatTemplate) {
            argv += listOf("--chat-template", "chatml")
        }

        val builder = ProcessBuilder(argv)
            .directory(home)
            .redirectErrorStream(true)
        val environment = builder.environment()
        environment.clear()
        environment["LLAMA_API_KEY"] = key
        environment["HOME"] = home.absolutePath
        environment["TMPDIR"] = tmp.absolutePath
        environment["LLAMA_CACHE"] = cache.absolutePath

        lastArgv = argv
        lastEnvNames = environment.keys.sorted()
        sessionKey = key
        exitCode = null
        stopping = false
        _state.value = EngineState.Starting(model.id, model.displayName)

        synchronized(log) { log.clear() }
        val started = try {
            builder.start()
        } catch (t: Throwable) {
            throw fail("Could not start the model engine: ${t.message ?: t.javaClass.simpleName}")
        }
        process = started
        writePid(pidOf(started))
        monitor(started)

            val ready = waitUntilReady(started, port, key)
        if (!ready) {
            val code = exitCode
            stopLocked(silent = true)
            throw fail(exitMessage(code))
        }

        val props = fetchProps(port, key)
        actualCtx = props.nCtx
        supportsTools = props.supportsTools
        currentModelId = model.id
        currentModelName = model.displayName
        currentPort = port
        lastUsedAt = System.currentTimeMillis()
        val endpoint = LocalEndpoint("http://127.0.0.1:$port/v1", key)
        this.endpoint = endpoint
        _state.value = EngineState.Running(model.id, model.displayName, port, actualCtx, supportsTools)
        return endpoint
    }

    private fun monitor(process: Process) {
        scope.launch(Dispatchers.IO) {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> appendLog(line) }
                }
            } catch (_: Throwable) {
                // The stream closes when the process is destroyed.
            }
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            exitCode = code
            if (stopping) return@launch
            // A newer start replaced us; don't report the old process as a failure.
            if (this@LlamaServerManager.process !== process) return@launch
            val message = exitMessage(code)
            endpoint = null
            this@LlamaServerManager.process = null
            currentModelId = null
            _state.value = EngineState.Error(message, diagnostics())
        }
    }

    private suspend fun stopLocked(silent: Boolean) {
        stopping = true
        val current = process
        process = null
        endpoint = null
        currentModelId = null
        currentPort = 0
        actualCtx = null
        supportsTools = null
        sessionKey = null
        if (current != null && current.isAlive) {
            runCatching { current.destroy() }
            val exited = runCatching { current.waitFor(3, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) runCatching { current.destroyForcibly() }
        }
        deletePid()
        stopping = false
        if (!silent) _state.value = EngineState.Stopped
    }

    private suspend fun idleCheck() {
        val minutes = settingsRepository.settings.first().llamaIdleMinutes
        if (minutes <= 0) return
        if (process?.isAlive != true) return
        if (hasRequestsInFlight) return
        val idleMs = System.currentTimeMillis() - lastUsedAt
        if (idleMs >= minutes * 60_000L) {
            mutex.withLock { stopLocked(silent = false) }
        }
    }

    private data class Props(val nCtx: Long?, val supportsTools: Boolean?)

    private fun fetchProps(port: Int, key: String): Props {
        val request = Request.Builder()
            .url("http://127.0.0.1:$port/props")
            .header("Authorization", "Bearer $key")
            .get()
            .build()
        return runCatching {
            controlClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                val generation = root?.get("default_generation_settings") as? JsonObject
                val nCtx = generation?.get("n_ctx")?.jsonPrimitive?.longOrNull
                    ?: root?.get("n_ctx")?.jsonPrimitive?.longOrNull
                val caps = root?.get("chat_template_caps") as? JsonObject
                val supportsTools = caps?.get("supports_tools")?.jsonPrimitive?.booleanOrNull
                    ?: caps?.get("tools")?.jsonPrimitive?.booleanOrNull
                    ?: root?.get("supports_tools")?.jsonPrimitive?.booleanOrNull
                Props(nCtx, supportsTools)
            }
        }.getOrDefault(Props(null, null))
    }

    private fun waitUntilReady(process: Process, port: Int, key: String): Boolean {
        val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) return false
            val request = Request.Builder()
                .url("http://127.0.0.1:$port/health")
                .header("Authorization", "Bearer $key")
                .get()
                .build()
            val code = runCatching {
                controlClient.newCall(request).execute().use { it.code }
            }.getOrDefault(-1)
            if (code == 200) return true
            if (code == 503) {
                Thread.sleep(POLL_MS)
                continue
            }
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun runVersionCheck(binary: File): String? {
        val result = runCatching {
            val started = ProcessBuilder(binary.absolutePath, "--version")
                .redirectErrorStream(true)
                .start()
            val output = started.inputStream.bufferedReader().use { it.readText() }
            val finished = started.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                started.destroyForcibly()
                versionOutput = output.take(4_000)
                return "The llama.cpp engine did not respond to --version."
            }
            versionOutput = output.take(4_000)
            val code = started.exitValue()
            if (code == 0) {
                verifiedBinaries.add(binary.absolutePath)
                null
            } else {
                "The llama.cpp engine is not usable on this device (exit $code)."
            }
        }
        return result.getOrElse {
            "Could not run the llama.cpp engine: ${it.message ?: it.javaClass.simpleName}"
        }
    }

    private fun exitMessage(code: Int?): String = when (code) {
        137 -> "The system ran out of memory and stopped the model."
        132 -> "This build uses CPU instructions your phone doesn't support."
        139 -> "The model engine crashed."
        null -> "The model engine stopped before it was ready."
        else -> "The model engine stopped (exit $code)."
    }

    private fun fail(message: String): LlamaException {
        _state.value = EngineState.Error(message, diagnostics())
        val tail = lastLogTail(200)
        val report = if (tail.isBlank() && versionOutput.isNotBlank()) {
            "--version output:\n$versionOutput"
        } else {
            tail
        }
        return LlamaException(message, report.take(20_000))
    }

    private fun appendLog(line: String) {
        val key = sessionKey
        val safe = if (key.isNullOrBlank()) line else line.replace(key, "[redacted]")
        synchronized(log) {
            log.addLast(safe.take(500))
            while (log.size > MAX_LOG_LINES) log.removeFirst()
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use {
        it.localPort
    }

    /** PID of a launched process; [Process.pid] is not available on Android. */
    private fun pidOf(process: Process): Long = runCatching {
        val field = process.javaClass.getDeclaredField("pid")
        field.isAccessible = true
        (field.get(process) as? Number)?.toLong() ?: -1L
    }.getOrDefault(-1L)

    private fun randomKey(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun estimateKvBytes(model: LocalModelEntity): Long {
        val layers = model.blockCount
        val ctx = model.nCtx.toLong()
        val embed = model.embeddingLength
        val heads = model.headCount
        val headsKv = model.headCountKv.takeIf { it > 0 } ?: heads
        if (layers <= 0L || ctx <= 0L || embed <= 0L) return 0L
        val embedKv = if (heads > 0L) embed * headsKv / heads else embed
        return 2L * layers * ctx * embedKv * 2L
    }

    private fun pidFile(): File = File(context.filesDir, "llama/server.pid")

    private fun writePid(pid: Long) = runCatching {
        pidFile().parentFile?.mkdirs()
        pidFile().writeText(pid.toString())
    }

    private fun deletePid() = runCatching { pidFile().delete() }

    companion object {
        private const val TAG = "LlamaServer"
        private const val READY_TIMEOUT_MS = 180_000L
        private const val POLL_MS = 500L
        private const val IDLE_CHECK_MS = 30_000L
        private const val MAX_LOG_LINES = 300

        /** Kills a server left behind by a previous process. */
        fun killLeftover(context: Context) {
            val file = File(context.filesDir, "llama/server.pid")
            if (!file.isFile) return
            val pid = runCatching { file.readText().trim().toInt() }.getOrNull()
            file.delete()
            if (pid == null || pid <= 0) return
            val cmdline = runCatching {
                File("/proc/$pid/cmdline").readText()
            }.getOrNull().orEmpty()
            if (!cmdline.contains("libllama-server")) return
            Log.w(TAG, "Killing leftover model engine pid $pid")
            runCatching { android.os.Process.killProcess(pid) }
        }
    }
}
