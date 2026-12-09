package com.knox.app.vm

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.local.EngineState
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelException
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.local.LocalTransferRegistry
import com.knox.app.data.local.MeteredDownloadException
import com.knox.app.data.local.TransferProgress
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LocalModelsViewModel(
    private val repository: LocalModelRepository,
    private val llama: LlamaServerManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val models: StateFlow<List<LocalModelEntity>> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val progress: StateFlow<Map<String, TransferProgress>> = LocalTransferRegistry.progress
    val engine: StateFlow<EngineState> = llama.state
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events

    private val _linkError = MutableStateFlow<String?>(null)
    val linkError: StateFlow<String?> = _linkError.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    data class MeteredDownload(val url: String, val token: String, val bytes: Long)

    private val _metered = MutableStateFlow<MeteredDownload?>(null)
    val metered: StateFlow<MeteredDownload?> = _metered.asStateFlow()

    private val _downloadReport = MutableStateFlow<String?>(null)
    val downloadReport: StateFlow<String?> = _downloadReport.asStateFlow()

    val supported: Boolean get() = llama.supported
    val engineVersion: String? get() = llama.engineVersion
    val freeStorage: Long get() = repository.freeStorageBytes()

    fun hasDownloadReport(model: LocalModelEntity): Boolean = repository.hasReport(model.id)

    fun showDownloadReport(model: LocalModelEntity) {
        viewModelScope.launch {
            _downloadReport.value = repository.readReport(model.id)
        }
    }

    fun dismissDownloadReport() {
        _downloadReport.value = null
    }

    fun clearLinkError() {
        _linkError.value = null
    }

    fun downloadLink(url: String, token: String, allowMetered: Boolean = false) {
        if (_busy.value) return
        _busy.value = true
        _linkError.value = null
        viewModelScope.launch {
            try {
                repository.addFromLink(url, token, allowMetered)
                _events.tryEmit("Download started")
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: MeteredDownloadException) {
                _metered.value = MeteredDownload(url, token, t.bytes)
            } catch (t: LocalModelException) {
                _linkError.value = t.message ?: "Couldn't add the model."
            } catch (t: Exception) {
                _linkError.value = t.message ?: "Couldn't add the model."
            } finally {
                _busy.value = false
            }
        }
    }

    fun confirmMeteredDownload() {
        val pending = _metered.value ?: return
        _metered.value = null
        downloadLink(pending.url, pending.token, allowMetered = true)
    }

    fun dismissMeteredDownload() {
        _metered.value = null
    }

    fun importUri(uri: Uri, name: String?) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                repository.addFromUri(uri, name)
                _events.tryEmit("Import started")
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: LocalModelException) {
                _events.tryEmit(t.message ?: "Couldn't import the model.")
            } catch (t: Exception) {
                _events.tryEmit(t.message ?: "Couldn't import the model.")
            } finally {
                _busy.value = false
            }
        }
    }

    fun delete(model: LocalModelEntity) {
        viewModelScope.launch {
            runCatching { repository.delete(model) }
                .onFailure { _events.tryEmit(it.message ?: "Couldn't delete the model") }
        }
    }

    fun rename(model: LocalModelEntity, name: String) {
        viewModelScope.launch { repository.rename(model, name) }
    }

    fun setContext(model: LocalModelEntity, tokens: Int) {
        viewModelScope.launch { repository.setContext(model, tokens) }
    }

    fun cancel(model: LocalModelEntity) {
        repository.cancel(model)
    }

    fun retry(model: LocalModelEntity) {
        viewModelScope.launch {
            try {
                repository.retry(model)
            } catch (t: Exception) {
                _events.tryEmit(t.message ?: "Pick the file again to retry.")
            }
        }
    }

    fun stopServer() {
        viewModelScope.launch { runCatching { llama.stop() } }
    }

    fun setThreads(value: Int) {
        viewModelScope.launch { settingsRepository.setLlamaThreads(value) }
    }

    fun setIdleMinutes(value: Int) {
        viewModelScope.launch { settingsRepository.setLlamaIdleMinutes(value) }
    }

    fun selectModel(model: LocalModelEntity) {
        viewModelScope.launch {
            settingsRepository.setActiveModel(AppSettings.LOCAL_PROVIDER_ID, model.id)
        }
    }

    fun serverLog(): String = llama.lastLogTail(300)

    fun engineReport(): String = llama.diagnostics()
}
