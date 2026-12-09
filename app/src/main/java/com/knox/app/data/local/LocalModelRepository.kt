package com.knox.app.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.knox.app.data.crypto.CryptoManager
import com.knox.app.data.db.LocalModelDao
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class LocalModelException(message: String) : Exception(message)

/** A large download was paused because the active network is metered. */
class MeteredDownloadException(val bytes: Long) : Exception("Metered network")

/** Room rows plus the model files and transfers that belong to them. */
class LocalModelRepository(
    private val context: Context,
    private val dao: LocalModelDao,
    private val crypto: CryptoManager,
    private val settingsRepository: SettingsRepository,
    private val llama: LlamaServerManager,
    private val client: OkHttpClient,
) {

    fun observeAll(): Flow<List<LocalModelEntity>> = dao.observeAll()

    suspend fun get(id: String): LocalModelEntity? = dao.getById(id)

    fun modelFile(id: String): File = File(File(context.filesDir, "llama/models"), "$id.gguf")

    fun partialFile(id: String): File = File(File(context.filesDir, "llama/models"), "$id.gguf.part")

    fun partMetaFile(id: String): File = File(File(context.filesDir, "llama/models"), "$id.gguf.part.meta")

    fun reportFile(id: String): File = File(File(context.filesDir, "llama/models"), "$id.gguf.report.txt")

    fun hasReport(id: String): Boolean = reportFile(id).isFile

    suspend fun readReport(id: String): String = withContext(Dispatchers.IO) {
        runCatching { reportFile(id).readText().take(8_000) }.getOrDefault("")
    }

    fun tokenFile(id: String): File = File(File(context.filesDir, "llama/tokens"), "$id.token")

    fun freeStorageBytes(): Long = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)

    suspend fun delete(model: LocalModelEntity) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(model.id))
        if (llama.isRunningModel(model.id)) llama.stop()
        runCatching { modelFile(model.id).delete() }
        runCatching { partialFile(model.id).delete() }
        runCatching { partMetaFile(model.id).delete() }
        runCatching { reportFile(model.id).delete() }
        runCatching { tokenFile(model.id).delete() }
        dao.delete(model.id)
        val current = settingsRepository.settings.first()
        if (current.activeProviderId == AppSettings.LOCAL_PROVIDER_ID && current.activeModelId == model.id) {
            settingsRepository.setActiveModel(-1L, "")
        }
    }

    suspend fun rename(model: LocalModelEntity, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        dao.upsert(model.copy(displayName = trimmed))
    }

    suspend fun setContext(model: LocalModelEntity, tokens: Int) {
        val max = model.trainCtx.takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
            ?: 32768
        dao.upsert(model.copy(nCtx = tokens.coerceIn(512, max)))
    }

    suspend fun setStatus(id: String, status: String) {
        val model = dao.getById(id) ?: return
        dao.upsert(model.copy(status = status, errorMessage = null))
    }

    suspend fun setFailure(id: String, message: String?) {
        val model = dao.getById(id) ?: return
        dao.upsert(model.copy(status = "failed", errorMessage = message))
    }

    /** Stores the link target and queues the download. */
    suspend fun addFromLink(
        rawUrl: String,
        accessToken: String,
        allowMetered: Boolean = false,
    ): LocalModelEntity = withContext(Dispatchers.IO) {
        val url = normalizeLink(rawUrl)
        if (url.isBlank()) throw LocalModelException("Enter a link to a GGUF file.")
        if (!url.startsWith("https://", ignoreCase = true)) {
            throw LocalModelException("Use an https link to a GGUF file.")
        }
        val baseName = url.substringBefore('?').substringAfterLast('/')
        if (!baseName.endsWith(".gguf", ignoreCase = true)) {
            throw LocalModelException("The link must point to a .gguf file.")
        }
        if (SHARD_PATTERN.containsMatchIn(baseName)) {
            throw LocalModelException("Split GGUF files aren't supported. Pick a single merged file.")
        }
        if (MMPROJ_PATTERN.containsMatchIn(baseName)) {
            throw LocalModelException("Vision projector files aren't supported.")
        }
        if (dao.findBySourceUrl(url) != null) throw LocalModelException("Already added.")

        val token = accessToken.trim().takeIf { it.isNotEmpty() && isHuggingFace(url) }.orEmpty()
        val plan = resolveRemote(url, token)
        val size = plan.size
        if (size == null || size <= 0L) {
            throw LocalModelException("Couldn't read the file size from that link.")
        }
        if (dao.findDuplicate(plan.fileName, size) != null) throw LocalModelException("Already added.")
        val free = freeStorageBytes()
        if (free > 0L && free < size + 256L * 1024 * 1024) {
            throw LocalModelException("Not enough free storage for this model.")
        }
        if (!allowMetered && size > 100L * 1024 * 1024 && isMetered()) {
            throw MeteredDownloadException(size)
        }
        val id = UUID.randomUUID().toString()
        val display = plan.fileName.removeSuffix(".gguf").trim().ifBlank { "Local model" }
        val model = LocalModelEntity(
            id = id,
            displayName = display,
            fileName = plan.fileName,
            sizeBytes = size,
            sourceType = "link",
            sourceUrl = url,
            status = "downloading",
            addedAt = System.currentTimeMillis(),
            quantization = quantizationFromFileName(plan.fileName),
            etag = plan.etag,
        )
        File(context.filesDir, "llama/models").mkdirs()
        if (token.isNotEmpty()) {
            val encrypted = crypto.encrypt(token)
            if (encrypted.isNotEmpty()) {
                tokenFile(id).parentFile?.mkdirs()
                tokenFile(id).writeText(encrypted)
            }
        }
        dao.upsert(model)
        enqueue(model, workDataOf())
        model
    }

    /** Queues a copy from a picked document. */
    suspend fun addFromUri(uri: Uri, suggestedName: String?): LocalModelEntity = withContext(Dispatchers.IO) {
        val fileName = resolveImportName(uri, suggestedName)
        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            throw LocalModelException("Pick a .gguf file.")
        }
        if (SHARD_PATTERN.containsMatchIn(fileName)) {
            throw LocalModelException("Split GGUF files aren't supported. Pick a single merged file.")
        }
        if (MMPROJ_PATTERN.containsMatchIn(fileName)) {
            throw LocalModelException("Vision projector files aren't supported.")
        }
        val size = querySize(uri) ?: throw LocalModelException("Couldn't read that file's size.")
        if (size <= 0L) throw LocalModelException("That file is empty.")
        val header = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = ByteArray(4)
                val read = input.read(bytes)
                if (read == 4) bytes else null
            }
        }.getOrNull()
        if (header == null || String(header, Charsets.US_ASCII) != "GGUF") {
            throw LocalModelException("That file isn't a GGUF model.")
        }
        val free = freeStorageBytes()
        if (free > 0L && free < size + 256L * 1024 * 1024) {
            throw LocalModelException("Not enough free storage for this model.")
        }
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // The one-time grant is enough for the copy.
        }
        val id = UUID.randomUUID().toString()
        val model = LocalModelEntity(
            id = id,
            displayName = fileName.removeSuffix(".gguf").trim().ifBlank { "Local model" },
            fileName = fileName,
            sizeBytes = size,
            sourceType = "file",
            status = "importing",
            addedAt = System.currentTimeMillis(),
            quantization = quantizationFromFileName(fileName),
        )
        File(context.filesDir, "llama/models").mkdirs()
        dao.upsert(model)
        enqueue(model, workDataOf(KEY_URI to uri.toString()))
        model
    }

    suspend fun retry(model: LocalModelEntity) {
        if (model.sourceType == "link" && !model.sourceUrl.isNullOrBlank()) {
            dao.upsert(model.copy(status = "downloading", errorMessage = null))
            enqueue(model, workDataOf())
        } else {
            throw LocalModelException("Pick the file again to retry the import.")
        }
    }

    suspend fun updateSize(id: String, size: Long) {
        val model = dao.getById(id) ?: return
        if (size > 0L && model.sizeBytes != size) dao.upsert(model.copy(sizeBytes = size))
    }

    /** Re-reads the remote headers; the worker does this at the start of every run. */
    suspend fun resolveForDownload(url: String, token: String): DownloadPlan =
        withContext(Dispatchers.IO) { resolveRemote(url, token) }

    fun cancel(model: LocalModelEntity) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(model.id))
    }

    suspend fun applyMetadata(id: String, metadata: GgufReader.Metadata) {
        val model = dao.getById(id) ?: return
        val detected = InstructDetector.detect(
            metadata.name.ifBlank { model.displayName },
            model.fileName,
            metadata.hasChatTemplate,
        )
        val trainCtx = metadata.trainContext.takeIf { it >= 512L } ?: 0L
        val nCtx = when {
            trainCtx <= 0L -> model.nCtx
            model.nCtx.toLong() > trainCtx -> trainCtx.toInt()
            else -> model.nCtx
        }
        dao.upsert(
            model.copy(
                displayName = metadata.name.ifBlank { model.displayName }.trim(),
                generalName = metadata.name.trim(),
                architecture = metadata.architecture,
                sizeLabel = metadata.sizeLabel,
                quantization = model.quantization.takeIf { it != "GGUF" }
                    ?: quantizationFromFileName(model.fileName),
                trainCtx = trainCtx,
                nCtx = nCtx,
                hasChatTemplate = metadata.hasChatTemplate,
                isInstruct = detected.isInstruct,
                blockCount = metadata.blockCount,
                embeddingLength = metadata.embeddingLength,
                headCount = metadata.headCount,
                headCountKv = metadata.headCountKv,
                chatTemplate = metadata.chatTemplate,
                status = "ready",
                errorMessage = null,
            ),
        )
    }

    /** Marks rows whose worker died with the process as failed but resumable. */
    suspend fun recoverInterrupted() = withContext(Dispatchers.IO) {
        val workManager = WorkManager.getInstance(context)
        dao.getAll().forEach { model ->
            if (model.status == "ready" && !modelFile(model.id).isFile) {
                dao.upsert(model.copy(status = "missing"))
                return@forEach
            }
            if (model.status != "downloading" && model.status != "importing") return@forEach
            val running = runCatching {
                workManager.getWorkInfosForUniqueWork(workName(model.id))
                    .get(10, TimeUnit.SECONDS)
                    .any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
            }.getOrDefault(false)
            if (!running) {
                dao.upsert(
                    model.copy(
                        status = "failed",
                        errorMessage = "The transfer was interrupted. Tap Retry.",
                    ),
                )
            }
        }
    }

    fun workName(id: String): String = "model-transfer-$id"

    private fun enqueue(model: LocalModelEntity, extra: androidx.work.Data) {
        val data = androidx.work.Data.Builder()
            .putAll(extra)
            .putString(KEY_ID, model.id)
            .putString(KEY_SOURCE_TYPE, model.sourceType)
            .putString(KEY_URL, model.sourceUrl ?: "")
            .build()
        val request = androidx.work.OneTimeWorkRequestBuilder<ModelTransferWorker>()
            .setInputData(data)
            .addTag(workName(model.id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(model.id),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * Reads the size, file name and (when present) the SHA-256 of a remote
     * GGUF. The SHA-256 only comes from the first hop's `X-Linked-Etag`: on
     * Hugging Face the last hop is a CDN whose ETag is not a hash of the bytes.
     * Redirects are followed, so the chain is walked through `priorResponse`.
     */
    private fun resolveRemote(url: String, token: String): DownloadPlan {
        val builder = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply {
                if (token.isNotEmpty() && isHuggingFace(url)) {
                    header("Authorization", "Bearer $token")
                }
            }
        val head = runCatching {
            client.newCall(builder.head().build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw LocalModelException("Download failed (HTTP ${response.code}).")
                }
                response.toPlan(url)
            }
        }.getOrNull()
        if (head != null && (head.size ?: 0L) > 0L) return head

        val ranged = builder.get().header("Range", "bytes=0-0").build()
        return client.newCall(ranged).execute().use { response ->
            if (!response.isSuccessful && response.code != 416) {
                throw LocalModelException("Download failed (HTTP ${response.code}).")
            }
            response.toPlan(url)
        }
    }

    private fun okhttp3.Response.toPlan(url: String): DownloadPlan {
        val chain = mutableListOf<okhttp3.Response>()
        var cursor: okhttp3.Response? = this
        while (cursor != null) {
            chain.add(cursor)
            cursor = cursor.priorResponse
        }
        val ordered = chain.asReversed()
        val first = ordered.first()
        val last = ordered.last()
        val size = first.header("X-Linked-Size")?.toLongOrNull()
            ?: last.header("Content-Range")?.substringAfterLast('/', "")?.toLongOrNull()
            ?: last.header("Content-Length")?.toLongOrNull()
        return DownloadPlan(
            fileName = fileNameOf(
                last.header("Content-Disposition") ?: first.header("Content-Disposition"),
                url,
            ),
            size = size?.takeIf { it > 0L },
            sha256 = normalizeSha256(first.header("X-Linked-Etag")),
            etag = last.header("ETag")?.trim()?.takeIf { it.isNotEmpty() },
            hops = reportHops(),
        )
    }

    private fun normalizeLink(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.replace("/blob/", "/resolve/")
    }

    private fun isMetered(): Boolean = runCatching {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
            ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val caps = manager.getNetworkCapabilities(network) ?: return@runCatching false
        !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    private fun isHuggingFace(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "huggingface.co" || host == "hf.co"
    }

    private fun fileNameOf(contentDisposition: String?, url: String): String {
        val fromHeader = contentDisposition
            ?.substringAfter("filename*=UTF-8''", "")
            ?.substringBefore(';')
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: contentDisposition
                ?.substringAfter("filename=", "")
                ?.substringBefore(';')
                ?.trim()
                ?.trim('"')
                ?.takeIf { it.isNotBlank() }
        return fromHeader ?: url.substringBefore('?').substringAfterLast('/')
    }

    private fun resolveImportName(uri: Uri, suggested: String?): String {
        if (!suggested.isNullOrBlank() && suggested.endsWith(".gguf", ignoreCase = true)) return suggested
        val fromResolver = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull()
        return fromResolver?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "model.gguf"
    }

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                cursor.getLong(index)
            } else {
                null
            }
        }
    }.getOrNull()

    companion object {
        const val KEY_ID = "modelId"
        const val KEY_SOURCE_TYPE = "sourceType"
        const val KEY_URL = "url"
        const val KEY_URI = "uri"

        private val SHARD_PATTERN = Regex("-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)
        private val MMPROJ_PATTERN = Regex("mmproj", RegexOption.IGNORE_CASE)
    }
}
