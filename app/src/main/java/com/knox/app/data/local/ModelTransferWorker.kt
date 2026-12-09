package com.knox.app.data.local

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.knox.app.KnoxApp
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.export.KnoxJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

data class TransferProgress(
    val modelId: String,
    val bytes: Long,
    val total: Long,
    val speedBytesPerSecond: Long = 0L,
    val verifying: Boolean = false,
)

/** In-memory progress for the cards; never written to disk. */
object LocalTransferRegistry {
    private val _progress = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    val progress: StateFlow<Map<String, TransferProgress>> = _progress.asStateFlow()

    fun update(value: TransferProgress) {
        _progress.value = _progress.value + (value.modelId to value)
    }

    fun clear(modelId: String) {
        _progress.value = _progress.value - modelId
    }
}

class ModelTransferWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val modelId: String = inputData.getString(LocalModelRepository.KEY_ID).orEmpty()
    private val partial: File get() = container.localModelRepository.partialFile(modelId)
    private val metaFile: File get() = container.localModelRepository.partMetaFile(modelId)
    private val target: File get() = container.localModelRepository.modelFile(modelId)

    private val container: com.knox.app.AppContainer
        get() = (applicationContext as KnoxApp).container

    /** Everything the download report shows; filled as the transfer goes. */
    private class TransferReport {
        var url: String = ""
        var step: String = "start"
        var error: String = ""
        var expectedSize: Long = 0L
        var partSize: Long = 0L
        var expectedSha256: String? = null
        var computedSha256: String? = null
        var attempts: Int = 0
        var hops: List<RemoteHop> = emptyList()
        val resumeStarts = mutableListOf<Long>()

        fun render(): String = buildString {
            val displayUrl = url.substringBefore('?').removePrefix("https://").removePrefix("http://")
            appendLine("Model download report")
            appendLine("URL: $displayUrl")
            appendLine("Failing step: $step")
            appendLine("Error: ${error.ifBlank { "(none)" }}")
            appendLine("Attempts: $attempts")
            appendLine("Resume start offsets: ${resumeStarts.joinToString(", ").ifBlank { "none" }}")
            appendLine("Expected size: $expectedSize bytes")
            appendLine("File size on disk: $partSize bytes")
            appendLine("Expected SHA-256: ${expectedSha256 ?: "not available (not verified)"}")
            appendLine("Computed SHA-256: ${computedSha256 ?: "not computed"}")
            appendLine(
                "Checksum verification: " + when {
                    expectedSha256 == null -> "Not verified"
                    computedSha256 == null -> "not completed"
                    else -> "completed"
                },
            )
            appendLine("HTTP hops:")
            if (hops.isEmpty()) {
                appendLine("  (none)")
            } else {
                hops.forEachIndexed { index, hop ->
                    appendLine("  ${index + 1}. ${hop.url} -> ${hop.status}")
                    hop.headers.forEach { (name, value) -> appendLine("     $name: $value") }
                }
            }
        }.take(8_000)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (modelId.isBlank()) return@withContext Result.failure()
        val repository = container.localModelRepository
        val model = repository.get(modelId) ?: return@withContext Result.failure()
        val sourceType = inputData.getString(LocalModelRepository.KEY_SOURCE_TYPE) ?: model.sourceType

        notificationManager().createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW),
        )
        runCatching { setForeground(foreground(0L, model.sizeBytes, model.displayName, false)) }

        val report = TransferReport()
        try {
            if (sourceType == "file") {
                val uri = inputData.getString(LocalModelRepository.KEY_URI)
                    ?.let(Uri::parse)
                    ?: throw LocalModelException("The picked file is no longer available.")
                report.url = "picked file: ${uri.lastPathSegment.orEmpty()}"
                report.step = "copy"
                import(uri, model.sizeBytes)
            } else {
                val url = inputData.getString(LocalModelRepository.KEY_URL)
                    ?: model.sourceUrl
                    ?: throw LocalModelException("The download link is missing.")
                val token = readToken()
                report.url = url
                report.step = "pre-flight"
                val plan = repository.resolveForDownload(url, token)
                report.hops = plan.hops
                plan.size?.takeIf { it > 0L }?.let { repository.updateSize(modelId, it) }
                report.expectedSize = plan.size ?: model.sizeBytes
                report.step = "download"
                download(url, token, plan, report)
                report.step = "verify"
                verify(plan, report)
                report.step = "gguf header"
                finalize(model)
            }
            repository.reportFile(modelId).delete()
            metaFile.delete()
            runCatching { repository.tokenFile(modelId).delete() }
            LocalTransferRegistry.clear(modelId)
            Result.success()
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                runCatching { partial.delete() }
                runCatching { metaFile.delete() }
                runCatching { repository.setStatus(modelId, "failed") }
            }
            LocalTransferRegistry.clear(modelId)
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Model transfer failed for $modelId", t)
            writeReport(t, report)
            withContext(NonCancellable) {
                runCatching {
                    repository.setFailure(modelId, t.message ?: "The transfer failed.")
                }
            }
            LocalTransferRegistry.clear(modelId)
            Result.failure()
        }
    }

    private sealed interface FetchResult {
        data object Complete : FetchResult
        data object AlreadyComplete : FetchResult
        data object Restart : FetchResult
    }

    private suspend fun download(
        url: String,
        token: String,
        plan: DownloadPlan,
        report: TransferReport,
    ) {
        val expectedTotal = plan.size?.takeIf { it > 0L } ?: 0L
        report.expectedSize = expectedTotal
        var attempt = 0
        while (true) {
            attempt++
            report.attempts = attempt
            if (attempt > 3) throw LocalModelException("The download didn't finish. Try again.")
            when (fetchOnce(url, token, expectedTotal, report)) {
                FetchResult.Complete, FetchResult.AlreadyComplete -> return
                FetchResult.Restart -> Unit
            }
        }
    }

    private suspend fun fetchOnce(
        url: String,
        token: String,
        expectedTotal: Long,
        report: TransferReport,
    ): FetchResult {
        val cleanUrl = url.substringBefore('?')
        val meta = readMeta()
        var start = if (partial.isFile) partial.length() else 0L
        val resumeEtag = meta
            ?.takeIf { start > 0L && it.url == cleanUrl && (expectedTotal == 0L || it.total == expectedTotal) }
            ?.etag
        if (start > 0L && resumeEtag == null) {
            partial.delete()
            start = 0L
        }
        report.resumeStarts.add(start)

        val request = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply {
                if (token.isNotEmpty()) header("Authorization", "Bearer $token")
                if (start > 0L) {
                    header("Range", "bytes=$start-")
                    if (!resumeEtag.isNullOrBlank()) header("If-Range", resumeEtag)
                }
            }
            .get()
            .build()

        val response = container.downloadClient.newCall(request).execute()
        response.use { resp ->
            report.hops = resp.reportHops()
            if (resp.code == 416) {
                if (expectedTotal > 0L && start == expectedTotal) return FetchResult.AlreadyComplete
                partial.delete()
                metaFile.delete()
                report.step = "restart (HTTP 416)"
                return FetchResult.Restart
            }
            if (resp.code != 200 && resp.code != 206) {
                throw LocalModelException("Download failed (HTTP ${resp.code}).")
            }
            val encoding = resp.header("Content-Encoding")
            if (encoding != null && !encoding.equals("identity", ignoreCase = true)) {
                throw LocalModelException("The server sent compressed data.")
            }

            val contentRange = resp.header("Content-Range")
            val rangeStart = contentRange
                ?.substringAfter("bytes ", "")
                ?.substringBefore('-')
                ?.toLongOrNull()
            val total = expectedTotal.takeIf { it > 0L }
                ?: contentRange?.substringAfterLast('/', "")?.toLongOrNull()
                ?: resp.body?.contentLength()?.takeIf { it > 0L }
                ?: 0L

            val appendFrom: Long
            if (resp.code == 206) {
                if (rangeStart != start) {
                    partial.delete()
                    metaFile.delete()
                    report.step = "restart (Content-Range mismatch)"
                    return FetchResult.Restart
                }
                appendFrom = rangeStart ?: 0L
                if (appendFrom == 0L) partial.delete()
            } else {
                // A server that ignores Range or If-Range answers 200 with the
                // whole file; anything already on disk must be dropped.
                if (start > 0L) {
                    partial.delete()
                    report.step = "restart (Range ignored)"
                }
                appendFrom = 0L
            }

            writeMeta(cleanUrl, resp.header("ETag"), total)
            val body = resp.body ?: throw LocalModelException("The server returned an empty file.")
            partial.parentFile?.mkdirs()
            FileOutputStream(partial, appendFrom > 0L).use { output ->
                copyWithProgress(
                    input = body.byteStream(),
                    output = output,
                    already = appendFrom,
                    total = total,
                    name = target.nameWithoutExtension,
                )
            }

            report.partSize = partial.length()
            if (total > 0L && report.partSize > total) {
                partial.delete()
                metaFile.delete()
                report.step = "restart (file larger than expected)"
                return FetchResult.Restart
            }
            return FetchResult.Complete
        }
    }

    /**
     * Hashes the finished `.part` file from disk, never while downloading, so
     * the digest always covers every byte, including a resumed prefix.
     */
    private suspend fun verify(plan: DownloadPlan, report: TransferReport) {
        val total = partial.length()
        report.partSize = total
        val expectedTotal = plan.size?.takeIf { it > 0L } ?: 0L
        if (expectedTotal > 0L) {
            if (total < expectedTotal) {
                report.step = "size check"
                throw LocalModelException(
                    "Incomplete download (${formatBytes(total)} of ${formatBytes(expectedTotal)}).",
                )
            }
            if (total > expectedTotal) {
                partial.delete()
                metaFile.delete()
                report.step = "size check"
                throw LocalModelException("The downloaded file was larger than expected. Try again.")
            }
        }
        val expected = plan.sha256
        report.expectedSha256 = expected
        report.step = "hash"
        if (expected == null) {
            report.computedSha256 = null
            report.step = "not verified"
            return
        }
        val computed = sha256(partial)
        report.computedSha256 = computed
        if (!computed.equals(expected, ignoreCase = true)) {
            partial.delete()
            metaFile.delete()
            report.step = "hash comparison"
            throw LocalModelException("Checksum mismatch. The file was not downloaded correctly.")
        }
    }

    private suspend fun import(uri: Uri, expectedSize: Long) {
        val input = applicationContext.contentResolver.openInputStream(uri)
            ?: throw LocalModelException("Couldn't open the picked file.")
        input.use { source ->
            partial.parentFile?.mkdirs()
            FileOutputStream(partial, false).use { output ->
                copyWithProgress(
                    input = source,
                    output = output,
                    already = 0L,
                    total = expectedSize,
                    name = target.nameWithoutExtension,
                )
            }
        }
    }

    private suspend fun copyWithProgress(
        input: InputStream,
        output: FileOutputStream,
        already: Long,
        total: Long,
        name: String,
    ) {
        val buffer = ByteArray(128 * 1024)
        var written = already
        var lastUpdate = 0L
        var lastBytes = written
        var speed = 0L
        while (true) {
            if (isStopped) throw CancellationException("Transfer cancelled")
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            written += read
            val now = System.currentTimeMillis()
            if (now - lastUpdate >= 250L) {
                val elapsed = (now - lastUpdate).coerceAtLeast(1L)
                speed = ((written - lastBytes) * 1000L / elapsed).coerceAtLeast(0L)
                lastBytes = written
                lastUpdate = now
                LocalTransferRegistry.update(TransferProgress(modelId, written, total, speed))
                runCatching {
                    setProgress(
                        androidx.work.workDataOf(
                            "bytes" to written,
                            "total" to total,
                        ),
                    )
                }
                runCatching { setForeground(foreground(written, total, name, false)) }
            }
        }
        LocalTransferRegistry.update(TransferProgress(modelId, written, total, speed))
    }

    private suspend fun finalize(model: LocalModelEntity) {
        val repository = container.localModelRepository
        if (!partial.isFile) throw LocalModelException("The model file is missing.")
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        metaFile.delete()
        val metadata = runCatching { GgufReader.read(target) }.getOrElse {
            target.delete()
            throw LocalModelException("Not a valid GGUF file.")
        }
        repository.applyMetadata(model.id, metadata)
        LocalTransferRegistry.clear(model.id)
    }

    private fun readMeta(): PartMeta? = runCatching {
        if (!metaFile.isFile) return@runCatching null
        KnoxJson.decodeFromString<PartMeta>(metaFile.readText())
    }.getOrNull()

    private fun writeMeta(url: String, etag: String?, total: Long) {
        runCatching {
            metaFile.writeText(KnoxJson.encodeToString(PartMeta(url, etag, total)))
        }
    }

    private fun writeReport(cause: Throwable, report: TransferReport) {
        report.error = cause.message ?: cause.javaClass.simpleName
        val onDisk = runCatching {
            when {
                target.isFile -> target.length()
                partial.isFile -> partial.length()
                else -> 0L
            }
        }.getOrDefault(0L)
        if (onDisk > 0L) report.partSize = onDisk
        runCatching {
            val file = container.localModelRepository.reportFile(modelId)
            file.parentFile?.mkdirs()
            file.writeText(report.render())
        }
    }

    private fun readToken(): String {
        val file = container.localModelRepository.tokenFile(modelId)
        if (!file.isFile) return ""
        val encrypted = runCatching { file.readText() }.getOrDefault("")
        if (encrypted.isBlank()) return ""
        return runCatching { container.crypto.decrypt(encrypted) }.getOrDefault("")
    }

    private fun notificationManager(): NotificationManager =
        applicationContext.getSystemService(NotificationManager::class.java)

    private fun foreground(bytes: Long, total: Long, name: String, verifying: Boolean): ForegroundInfo {
        val manager = notificationManager()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW),
        )
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(this.id)
        val text = when {
            verifying -> "Verifying..."
            total > 0L -> "${formatBytes(bytes)} / ${formatBytes(total)}"
            else -> formatBytes(bytes)
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $name")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(if (total > 0L) 100 else 0, if (total > 0L) ((bytes * 100) / total).toInt() else 0, total <= 0L)
            .addAction(0, "Cancel", cancel)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private suspend fun sha256(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        val total = file.length()
        var done = 0L
        var lastUpdate = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                if (isStopped) throw CancellationException("Transfer cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                done += read
                val now = System.currentTimeMillis()
                if (now - lastUpdate >= 250L || done == total) {
                    lastUpdate = now
                    LocalTransferRegistry.update(
                        TransferProgress(modelId, done, total, 0L, verifying = true),
                    )
                }
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "ModelTransfer"
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 4101
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) "${bytes} B" else String.format(java.util.Locale.US, "%.1f %s", value, units[index])
}
