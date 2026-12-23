package com.knox.app.vm

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.skills.DiscoveredSkill
import com.knox.app.skills.InstalledSkill
import com.knox.app.skills.SkillFetchResult
import com.knox.app.skills.SkillInputParser
import com.knox.app.skills.SkillRepository
import com.knox.app.skills.SkillSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * The state of the "find skills" flow of the settings.
 */
sealed interface SkillFindState {
    data object Idle : SkillFindState

    /** The repository is being downloaded. */
    data class Working(val input: String) : SkillFindState

    /** The skills of the repository are shown and can be selected. */
    data class Review(
        val source: SkillSource,
        val skills: List<DiscoveredSkill>,
        val selected: Set<String>,
        val folder: File,
    ) : SkillFindState

    /** The selected skills are being installed. */
    data class Installing(val count: Int) : SkillFindState

    /** The skills were installed. */
    data class Done(val count: Int) : SkillFindState

    /** Something went wrong; the message is shown under the field. */
    data class Error(val message: String) : SkillFindState
}

/** The state of one installed skill while it is updated. */
sealed interface SkillUpdateState {
    data object Idle : SkillUpdateState
    data object Updating : SkillUpdateState
    data object Updated : SkillUpdateState
    data object UpToDate : SkillUpdateState
    data class Failed(val message: String) : SkillUpdateState
}

/**
 * The view model of the skills pages.
 *
 * It only starts work and publishes the state; the repository owns the files
 * and the database.
 */
class SkillsViewModel(
    private val skillRepository: SkillRepository,
) : ViewModel() {

    /** Every installed skill. */
    val installed: StateFlow<List<InstalledSkill>> = skillRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _findState = MutableStateFlow<SkillFindState>(SkillFindState.Idle)
    val findState: StateFlow<SkillFindState> = _findState.asStateFlow()

    private val _updateStates = MutableStateFlow<Map<String, SkillUpdateState>>(emptyMap())
    val updateStates: StateFlow<Map<String, SkillUpdateState>> = _updateStates.asStateFlow()

    private var findJob: Job? = null

    /** The folder of the repository that is being reviewed. */
    private var currentFolder: File? = null

    /** Downloads a repository and shows the skills it contains. */
    fun find(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            _findState.value = SkillFindState.Error("Enter a repository like owner/repo.")
            return
        }
        val parsed = SkillInputParser.parse(trimmed)
        if (parsed is SkillInputParser.Result.Invalid) {
            _findState.value = SkillFindState.Error(parsed.message)
            return
        }
        val source = (parsed as SkillInputParser.Result.Parsed).source
        val only = parsed.only
        findJob?.cancel()
        _findState.value = SkillFindState.Working(trimmed)
        findJob = viewModelScope.launch {
            when (val result = skillRepository.fetch(source, only)) {
                is SkillFetchResult.Success -> {
                    val preselected = result.skills
                        .filter { skill -> shouldPreselect(skill) }
                        .map { it.name }
                        .toSet()
                    currentFolder = result.folder
                    _findState.value = SkillFindState.Review(
                        source = result.source,
                        skills = result.skills,
                        selected = preselected,
                        folder = result.folder,
                    )
                }

                is SkillFetchResult.Failure -> {
                    _findState.value = SkillFindState.Error(result.message)
                }
            }
        }
    }

    /** Cancels a running download. */
    fun cancelFind() {
        findJob?.cancel()
        findJob = null
        _findState.value = SkillFindState.Idle
    }

    /** A skill is already installed with the same content: it stays unchecked. */
    private suspend fun shouldPreselect(skill: DiscoveredSkill): Boolean {
        if (skill.tooLarge) return false
        val installed = installed.value.firstOrNull { it.name == skill.name } ?: return true
        // A different content is an update and is selected by default.
        val hash = skillRepository.hashOf(skill, currentFolder ?: return true)
        return installed.contentHash != hash
    }

    /** Selects or deselects one skill. */
    fun toggle(name: String) {
        val current = _findState.value as? SkillFindState.Review ?: return
        val selected = current.selected.toMutableSet()
        if (!selected.add(name)) selected.remove(name)
        _findState.value = current.copy(selected = selected)
    }

    /** Selects every skill. */
    fun selectAll() {
        val current = _findState.value as? SkillFindState.Review ?: return
        _findState.value = current.copy(selected = current.skills.map { it.name }.toSet())
    }

    /** Clears the selection. */
    fun clearSelection() {
        val current = _findState.value as? SkillFindState.Review ?: return
        _findState.value = current.copy(selected = emptySet())
    }

    /** Installs the selected skills. */
    fun install() {
        val current = _findState.value as? SkillFindState.Review ?: return
        val chosen = current.skills.filter { it.name in current.selected }
        if (chosen.isEmpty()) return
        _findState.value = SkillFindState.Installing(chosen.size)
        viewModelScope.launch {
            var count = 0
            for (skill in chosen) {
                val result = skillRepository.install(skill, current.source, current.folder)
                if (result.isSuccess) count++
            }
            skillRepository.deleteTemp(current.folder)
            _findState.value = if (count > 0) {
                SkillFindState.Done(count)
            } else {
                SkillFindState.Error("The skills could not be installed.")
            }
        }
    }

    /** Closes the review and forgets the downloaded repository. */
    fun dismiss() {
        val current = _findState.value as? SkillFindState.Review
        current?.let { skillRepository.deleteTemp(it.folder) }
        currentFolder = null
        findJob?.cancel()
        findJob = null
        _findState.value = SkillFindState.Idle
    }

    /** The `SKILL.md` of a skill of the review, without the frontmatter. */
    fun previewText(skill: DiscoveredSkill): String {
        val current = _findState.value as? SkillFindState.Review ?: return ""
        val file = File(current.folder, "${skill.folder}/SKILL.md")
        val text = runCatching { file.readText() }.getOrNull() ?: return ""
        val body = stripFrontmatter(text)
        return if (body.length <= MAX_PREVIEW) {
            body
        } else {
            body.take(MAX_PREVIEW) + "\n\n[truncated]"
        }
    }

    /** Enables or disables an installed skill. */
    fun setEnabled(name: String, enabled: Boolean) {
        viewModelScope.launch { skillRepository.setEnabled(name, enabled) }
    }

    /** Downloads the source of an installed skill again. */
    fun update(name: String) {
        if (_updateStates.value[name] == SkillUpdateState.Updating) return
        _updateStates.value = _updateStates.value + (name to SkillUpdateState.Updating)
        viewModelScope.launch {
            val result = skillRepository.update(name)
            val state = when (result) {
                is SkillRepository.UpdateResult.Updated -> SkillUpdateState.Updated
                SkillRepository.UpdateResult.UpToDate -> SkillUpdateState.UpToDate
                is SkillRepository.UpdateResult.Failed -> SkillUpdateState.Failed(result.message)
            }
            _updateStates.value = _updateStates.value + (name to state)
        }
    }

    /** Forgets the update state of a skill. */
    fun clearUpdate(name: String) {
        _updateStates.value = _updateStates.value - name
    }

    /** Removes an installed skill. */
    fun remove(name: String) {
        viewModelScope.launch {
            skillRepository.remove(name)
            Log.i(TAG, "Removed the skill $name")
        }
    }

    /** The files of an installed skill. */
    fun files(name: String) = skillRepository.listFiles(name)

    /** The `SKILL.md` of an installed skill. */
    fun installedText(name: String): String? = skillRepository.userSkillText(name)

    private fun stripFrontmatter(text: String): String {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.trimStart().startsWith("---")) return normalized
        val lines = normalized.split("\n")
        var index = 0
        while (index < lines.size && lines[index].trim().isEmpty()) index++
        if (index >= lines.size || lines[index].trim() != "---") return normalized
        index++
        while (index < lines.size && lines[index].trim() != "---") index++
        if (index >= lines.size) return normalized
        return lines.drop(index + 1).joinToString("\n").trimStart('\n')
    }

    private companion object {
        const val TAG = "SkillsViewModel"
        const val MAX_PREVIEW = 20 * 1024
    }
}
