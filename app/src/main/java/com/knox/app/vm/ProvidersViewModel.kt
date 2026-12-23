package com.knox.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ApiException
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.skills.SkillRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorModel(
    val modelId: String,
    val enabled: Boolean,
    val isCustom: Boolean = false,
    val contextLength: Long? = null,
    val supportsVision: Boolean? = null,
    val supportsReasoning: Boolean? = null,
    val supportsTools: Boolean? = null,
    /** Database row id once the model is saved; null for freshly loaded models. */
    val databaseId: Long? = null,
)

data class ProviderEditorState(
    val providerId: Long? = null,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val models: List<EditorModel> = emptyList(),
    val loading: Boolean = false,
    val status: String? = null,
    val error: String? = null,
)

class ProvidersViewModel(
    private val repository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    localModelRepository: LocalModelRepository,
    private val llama: LlamaServerManager,
    skillRepository: SkillRepository? = null,
) : ViewModel() {

    val providers: StateFlow<List<ProviderEntity>> = repository.observeProviders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val localModels: StateFlow<List<LocalModelEntity>> = localModelRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** How many skills are installed; the built-in one is not counted. */
    val skillCount: StateFlow<Int> = (skillRepository?.observeAll()
        ?: flowOf(emptyList()))
        .map { list -> list.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val localSupported: Boolean get() = llama.supported

    fun setThirdPartyEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setThirdPartyEnabled(enabled) }
    }

    fun setLocalModelsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLocalModelsEnabled(enabled) }
    }

    private val _editor = MutableStateFlow<ProviderEditorState?>(null)
    val editor: StateFlow<ProviderEditorState?> = _editor.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events

    fun startNewProvider() {
        _editor.value = ProviderEditorState()
    }

    fun startEditProvider(provider: ProviderEntity) {
        _editor.value = ProviderEditorState(
            providerId = provider.id,
            name = provider.name,
            baseUrl = provider.baseUrl,
            apiKey = repository.apiKeyOf(provider),
        )
        viewModelScope.launch {
            val models = repository.getModels(provider.id).map {
                EditorModel(
                    modelId = it.modelId,
                    enabled = it.enabled,
                    isCustom = it.isCustom,
                    contextLength = it.contextLength,
                    supportsVision = it.supportsVision,
                    supportsReasoning = it.supportsReasoning,
                    supportsTools = it.supportsTools,
                    databaseId = it.id,
                )
            }
            _editor.update { it?.copy(models = models) }
        }
    }

    fun closeEditor() {
        _editor.value = null
    }

    fun setName(value: String) = _editor.update { it?.copy(name = value, error = null) }

    fun setBaseUrl(value: String) = _editor.update { it?.copy(baseUrl = value, error = null) }

    fun setApiKey(value: String) = _editor.update { it?.copy(apiKey = value, error = null) }

    fun toggleModel(modelId: String) {
        val state = _editor.value ?: return
        val model = state.models.firstOrNull { it.modelId == modelId } ?: return
        val enabled = !model.enabled
        _editor.update { current ->
            current?.copy(
                models = current.models.map {
                    if (it.modelId == modelId) it.copy(enabled = enabled) else it
                },
            )
        }
        val databaseId = model.databaseId
        if (databaseId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { repository.setModelEnabled(databaseId, enabled) }
            }
        }
    }

    /**
     * Applies one enabled value to every model in [modelIds]. Saved rows are
     * written in a single batched Room transaction (chunks of at most 500 ids);
     * freshly loaded, unsaved rows keep the value in the editor until Save.
     */
    fun setModelsEnabled(modelIds: Collection<String>, enabled: Boolean) {
        val state = _editor.value ?: return
        val ids = modelIds.toSet()
        if (ids.isEmpty()) return
        val targets = state.models.filter { it.modelId in ids }
        if (targets.isEmpty()) return
        _editor.update { current ->
            current?.copy(
                models = current.models.map {
                    if (it.modelId in ids) it.copy(enabled = enabled) else it
                },
            )
        }
        val databaseIds = targets.mapNotNull { it.databaseId }
        if (databaseIds.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { repository.setModelsEnabled(databaseIds, enabled) }
            }
        }
    }

    fun loadModels() {
        val state = _editor.value ?: return
        if (state.baseUrl.isBlank()) {
            _editor.update { it?.copy(error = "Enter a base URL first.") }
            return
        }
        _editor.update { it?.copy(loading = true, status = null, error = null) }
        viewModelScope.launch {
            try {
                val ids = repository.loadModels(state.baseUrl, state.apiKey)
                val custom = state.models.filter { it.isCustom }
                val customIds = custom.map { it.modelId }.toSet()
                val existing = state.models.associateBy { it.modelId }
                val loaded = ids
                    .filter { it.id !in customIds }
                    .map {
                        val previous = existing[it.id]
                        EditorModel(
                            modelId = it.id,
                            enabled = previous?.enabled ?: true,
                            isCustom = false,
                            contextLength = it.contextLength,
                            supportsVision = it.supportsVision,
                            supportsReasoning = it.supportsReasoning,
                            supportsTools = it.supportsTools,
                            databaseId = previous?.databaseId,
                        )
                    }
                _editor.update {
                    it?.copy(
                        loading = false,
                        models = custom + loaded,
                        status = "${loaded.size} models loaded",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: ApiException) {
                _editor.update { it?.copy(loading = false, error = error.message ?: "Failed to load models") }
            }
        }
    }

    fun save() {
        val state = _editor.value ?: return
        if (state.name.isBlank() || state.baseUrl.isBlank()) {
            _editor.update { it?.copy(error = "Provider name and base URL are required.") }
            return
        }
        viewModelScope.launch {
            repository.saveProvider(
                id = state.providerId,
                name = state.name,
                baseUrl = state.baseUrl,
                apiKey = state.apiKey,
                models = state.models.map {
                    ModelEntity(
                        providerId = state.providerId ?: 0L,
                        modelId = it.modelId,
                        enabled = it.enabled,
                        isCustom = it.isCustom,
                        contextLength = it.contextLength,
                        supportsVision = it.supportsVision,
                        supportsReasoning = it.supportsReasoning,
                        supportsTools = it.supportsTools,
                    )
                },
            )
            _editor.value = null
            _events.tryEmit("Provider saved")
        }
    }

    fun delete() {
        val id = _editor.value?.providerId ?: return
        viewModelScope.launch {
            repository.deleteProvider(id)
            _editor.value = null
            _events.tryEmit("Provider deleted")
        }
    }
}