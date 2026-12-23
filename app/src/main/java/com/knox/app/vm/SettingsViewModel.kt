package com.knox.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.Appearance
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.workspace.WorkspaceManager
import com.knox.app.ide.IdeRunManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val workspaceManager: WorkspaceManager,
    private val ideRunManager: IdeRunManager? = null,
    private val turnRunner: TurnRunner? = null,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events

    private val _exportJson = MutableStateFlow<String?>(null)
    val exportJson: StateFlow<String?> = _exportJson.asStateFlow()

    fun setAppearance(value: Appearance) = viewModelScope.launch { settingsRepository.setAppearance(value) }

    fun setFontScale(value: Float) = viewModelScope.launch { settingsRepository.setFontScale(value) }

    fun setLanguage(value: String) = viewModelScope.launch { settingsRepository.setLanguage(value) }

    fun setSystemPrompt(value: String) = viewModelScope.launch { settingsRepository.setSystemPrompt(value) }

    fun setTemperature(value: Float) = viewModelScope.launch { settingsRepository.setTemperature(value) }

    fun setMaxTokens(value: Int?) = viewModelScope.launch { settingsRepository.setMaxTokens(value) }

    fun deleteAllWorkspaces() {
        viewModelScope.launch {
            ideRunManager?.stopAllChatRuns()
            // The workspaces of the running turns are gone: the turns end.
            turnRunner?.cancelAll()
            workspaceManager.deleteAll()
            _events.tryEmit("All workspaces deleted")
        }
    }

    fun requestExport() {
        viewModelScope.launch { _exportJson.value = chatRepository.exportJson() }
    }

    fun consumeExport() {
        _exportJson.value = null
    }

    fun importJson(text: String) {
        viewModelScope.launch {
            try {
                chatRepository.importJson(text)
                _events.tryEmit("Chats imported")
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: SerializationException) {
                _events.tryEmit("Import failed: ${error.message ?: "invalid file"}")
            }
        }
    }

    fun deleteAllChats() {
        viewModelScope.launch {
            ideRunManager?.stopAllChatRuns()
            turnRunner?.cancelAll()
            chatRepository.deleteAllChats()
            _events.tryEmit("All chats deleted")
        }
    }

    fun clearModels() {
        viewModelScope.launch {
            providerRepository.clearModels()
            _events.tryEmit("Cached models cleared")
        }
    }
}