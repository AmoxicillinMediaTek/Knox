package com.knox.app.data.local

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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
    private val target: File get() = container.localModelRepository.modelFile(modelId)

    private val container: com.knox.app.AppContainer
        get() = (applicationContext as KnoxApp).container

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (modelId.isBlank()) return@withContext Result.failure()
        val repository = container.localModelRepository
        val model = repository.get(modelId) ?: return@withContext Result.failure()
        val sourceType = inputData.getString(LocalModelRepository.KEY_SOURCE_TYPE) ?: model.sourceType

        notificationManager().createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW),
        )
        runCatching { setForeground(foreground(0L, model.sizeBytes, model.displayName, false)) }

        try {
            if (sourceType == "file") {
                val uri = inputData.getString(LocalModelRepository.KEY_URI)
                    ?.let(Uri::parse)
                    ?: throw LocalModelException("The picked file is no longer available.")
                import(uri, model.sizeBytes)
            } else {
                download(
                    url = inputData.getString(LocalModelRepository.KEY_URL)
                        ?: model.sourceUrl
                        ?: throw LocalModelException("The download link is missing."),
                    token = readToken(),
                    etag = inputData.getString(LocalModelRepository.KEY_ETAG)?.takeIf { it.isNotBlank() }
                        ?: model.etag,
                    expectedSize = model.sizeBytes,
                )
            }
            finalize(model)
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Model transfer failed for $modelId", t)
            withContext(Dispatchers.IO) {
                runCatching {
                    repository.setFailure(modelId, t.message ?: "The transfer failed.")
                }
            }
            LocalTransferRegistry.clear(modelId)
            Result.failure()
        } finally {
            runCatching { repository.tokenFile(modelId).delete() }
        }
    }

    private suspend fun download(url: String, token: String, etag: String?, expectedSize: Long) {
        val start = if (partial.isFile) partial.length() else 0L
        var attempt = 0
        while (true) {
            attempt++
            val request = Request.Builder()
                .url(url)
                .apply {
                    if (token.isNotEmpty()) header("Authorization", "Bearer $token")
                    if (start > 0L && !etag.isNullOrBlank()) {
                        header("Range", "bytes=$start-")
                        header("If-Range", etag)
                    } else if (start > 0L) {
                        header("Range", "bytes=$start-")
                    }
                }
                .get()
                .build()
            val response = container.downloadClient.newCall(request).execute()
            response.use { resp ->
                if (resp.code == 416 && attempt == 1) {
                    partial.delete()
                    return download(url, token, etag, expectedSize)
                }
                if (!resp.isSuccessful) {
                    throw LocalModelException("Download failed (HTTP ${resp.code}).")
                }
                val resume = resp.code == 206 && start > 0L
                val appendFrom = if (resume) start else 0L
                if (!resume) partial.delete()
                val contentLength = resp.body?.contentLength()?.takeIf { it > 0L } ?: -1L
                val total = if (expectedSize > 0L) {
                    expectedSize
                } else {
                    (resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull())
                        ?: (appendFrom + contentLength).takeIf { contentLength > 0L }
                        ?: 0L
                }
                val body = resp.body ?: throw LocalModelException("The server returned an empty file.")
                partial.parentFile?.mkdirs()
                FileOutputStream(partial, appendFrom > 0L).use { output ->
                    copyWithProgress(
                        input = body.byteStream(),
                        output = output,
                        modelId = modelId,
                        already = appendFrom,
                        total = total,
                        name = target.nameWithoutExtension,
                    )
                }
                val actual = partial.length()
                if (expectedSize > 0L && actual < expectedSize) {
                    throw LocalModelException("The download stopped early.")
                }
                val expectedHash = etag?.trim()?.trim('"')
                if (expectedHash != null && ETAG_SHA256.matches(expectedHash)) {
                    LocalTransferRegistry.update(
                        TransferProgress(modelId, actual, actual, 0L, verifying = true),
                    )
                    val digest = sha256(partial)
                    if (!digest.equals(expectedHash, ignoreCase = true)) {
                        partial.delete()
                        throw LocalModelException("The download was damaged in transit.")
                    }
                }
            }
            return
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
                    modelId = modelId,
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
        modelId: String,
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
        val metadata = runCatching { GgufReader.read(target) }.getOrElse {
            target.delete()
            throw LocalModelException("Not a valid GGUF file")
        }
        repository.applyMetadata(model.id, metadata)
        LocalTransferRegistry.clear(model.id)
    }

    private fun readToken(): String {
        val file = container.localModelRepository.tokenFile(modelId)
        if (!file.isFile) return ""
        val encrypted = runCatching { file.readText() }.getOrDefault("")
        if (encrypted.isBlank()) return ""
        return container.crypto.decrypt(encrypted)
    }

    override fun onStopped() {
        super.onStopped()
        runCatching { partial.delete() }
        LocalTransferRegistry.clear(modelId)
        runCatching {
            val repository = (applicationContext as KnoxApp).container.localModelRepository
            repository.tokenFile(modelId).delete()
            kotlinx.coroutines.runBlocking { repository.setStatus(modelId, "failed") }
        }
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

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "ModelTransfer"
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 4101
        private val ETAG_SHA256 = Regex("^[0-9a-fA-F]{64}$")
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
