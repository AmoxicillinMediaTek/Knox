package com.knox.app.viewer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.util.FileTypes
import com.knox.app.util.SniffKind
import com.knox.app.workspace.WorkspaceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

sealed interface ViewerContent {
    data class Text(
        val text: String,
        /** False for files over [FileTypes.MAX_EDIT_BYTES]. */
        val editable: Boolean,
        val large: Boolean,
    ) : ViewerContent

    data class Image(val file: File, val mime: String) : ViewerContent

    data class Info(
        val extension: String,
        val size: Long,
        val mime: String,
        val binary: Boolean,
    ) : ViewerContent
}

data class ViewerState(
    val loading: Boolean = true,
    val missing: Boolean = false,
    val name: String = "",
    val displayPath: String = "",
    val file: File? = null,
    val kind: SniffKind = SniffKind.TEXT,
    val mime: String = "text/plain",
    val content: ViewerContent? = null,
    val editing: Boolean = false,
    val readOnly: Boolean = true,
    val editorText: String = "",
    val originalText: String = "",
    val dirty: Boolean = false,
    val saving: Boolean = false,
    val saveError: String? = null,
    val fontSize: Float = 14f,
    val wordWrap: Boolean = false,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val markdownPreview: Boolean = false,
) {
    val canEdit: Boolean
        get() = (content as? ViewerContent.Text)?.editable == true
}

/**
 * Loads and saves one workspace file. It holds only the app context (never an
 * Activity) and keeps the editor text, dirty flag and cursor in the ViewModel so
 * rotation does not lose edits.
 */
class FileViewerViewModel(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val chatId: Long,
    private val rawPath: String,
) : ViewModel() {

    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(ViewerState(displayPath = displayPath(rawPath)))
    val state: StateFlow<ViewerState> = _state.asStateFlow()

    private val _conflict = MutableStateFlow(false)
    val conflict: StateFlow<Boolean> = _conflict.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var lastModified = 0L
    private var lastSize = 0L
    private var hasBom = false
    private var hadCrlf = false

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.update {
                    it.copy(fontSize = settings.editorFontSize, wordWrap = settings.editorWordWrap)
                }
            }
        }
        viewModelScope.launch { EditorLanguages.ensureInitialized(appContext) }
        load(replacingEdits = true)
    }

    fun reload() {
        _conflict.value = false
        load(replacingEdits = true)
    }

    private fun load(replacingEdits: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, missing = false) }
            val file = WorkspaceFiles.resolve(chatId, rawPath)
            if (file == null || !file.isFile) {
                _state.update {
                    it.copy(
                        loading = false,
                        missing = true,
                        name = rawPath.substringAfterLast('/'),
                        file = null,
                        content = null,
                    )
                }
                return@launch
            }
            val sniff = FileTypes.sniff(file)
            val name = file.name
            val mime = sniff.mime
            val size = file.length()
            lastModified = file.lastModified()
            lastSize = size
            val base = _state.value
            val display = displayPath(rawPath)

            when {
                sniff.kind == SniffKind.IMAGE -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            missing = false,
                            name = name,
                            displayPath = display,
                            file = file,
                            kind = sniff.kind,
                            mime = mime,
                            content = ViewerContent.Image(file, mime),
                            readOnly = true,
                            editing = false,
                            dirty = false,
                            saveError = null,
                        )
                    }
                }

                sniff.kind == SniffKind.BINARY || size > FileTypes.MAX_TEXT_BYTES -> {
                    _state.update {
                        it.copy(
                            loading = false,
                            missing = false,
                            name = name,
                            displayPath = display,
                            file = file,
                            kind = sniff.kind,
                            mime = mime,
                            content = ViewerContent.Info(
                                extension = FileTypes.extension(name).uppercase(Locale.US),
                                size = size,
                                mime = mime,
                                binary = sniff.kind == SniffKind.BINARY,
                            ),
                            readOnly = true,
                            editing = false,
                            dirty = false,
                            saveError = null,
                        )
                    }
                }

                else -> {
                    val decoded = runCatching { decodeText(file) }.getOrNull()
                    if (decoded == null) {
                        _state.update {
                            it.copy(
                                loading = false,
                                missing = false,
                                name = name,
                                displayPath = display,
                                file = file,
                                kind = SniffKind.BINARY,
                                mime = mime,
                                content = ViewerContent.Info(
                                    extension = FileTypes.extension(name).uppercase(Locale.US),
                                    size = size,
                                    mime = mime,
                                    binary = true,
                                ),
                                readOnly = true,
                                editing = false,
                                dirty = false,
                                saveError = null,
                            )
                        }
                        return@launch
                    }
                    hasBom = decoded.bom
                    hadCrlf = decoded.crlf
                    val editable = size <= FileTypes.MAX_EDIT_BYTES
                    val existingEdits = !replacingEdits && base.dirty
                    _state.update {
                        it.copy(
                            loading = false,
                            missing = false,
                            name = name,
                            displayPath = display,
                            file = file,
                            kind = sniff.kind,
                            mime = mime,
                            content = ViewerContent.Text(
                                text = decoded.text,
                                editable = editable,
                                large = size > FileTypes.MAX_EDIT_BYTES,
                            ),
                            readOnly = !editable,
                            editing = existingEdits && editable && it.editing,
                            editorText = if (existingEdits) it.editorText else decoded.text,
                            originalText = decoded.text,
                            dirty = existingEdits,
                            saveError = null,
                            saving = false,
                        )
                    }
                }
            }
        }
    }

    fun toggleEdit() {
        val current = _state.value
        if (!current.canEdit) return
        _state.update { it.copy(editing = !it.editing, saveError = null) }
    }

    fun setMarkdownPreview(preview: Boolean) {
        _state.update { it.copy(markdownPreview = preview) }
    }

    fun onTextChanged(text: String) {
        _state.update { current ->
            if (current.content !is ViewerContent.Text) current
            else current.copy(
                editorText = text,
                dirty = text != current.originalText,
                saveError = null,
            )
        }
    }

    fun onSelectionChanged(line: Int, column: Int) {
        _state.update { it.copy(cursorLine = line, cursorColumn = column) }
    }

    fun setWordWrap(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setEditorWordWrap(enabled) }
    }

    fun setFontSize(size: Float) {
        viewModelScope.launch { settingsRepository.setEditorFontSize(size) }
    }

    fun overwrite() {
        _conflict.value = false
        requestSave(force = true)
    }

    fun cancelConflict() {
        _conflict.value = false
        _state.update { it.copy(saving = false) }
    }

    fun requestSave(force: Boolean = false) {
        val current = _state.value
        val textContent = current.content as? ViewerContent.Text ?: return
        if (!textContent.editable || current.saving) return
        val text = current.editorText
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                // Resolve again: the path, workspace or file may have changed
                // while the page was open.
                val file = WorkspaceFiles.resolve(chatId, rawPath)
                if (file == null || !file.isFile) {
                    _state.update {
                        it.copy(
                            saving = false,
                            saveError = "Could not save this file. Your edits are kept.",
                        )
                    }
                    return@withContext
                }
                if (!force && (file.lastModified() != lastModified || file.length() != lastSize)) {
                    _state.update { it.copy(saving = false) }
                    _conflict.value = true
                    return@withContext
                }
                val bytes = encodeForDisk(text)
                val saved = runCatching { writeAtomically(file, bytes) }
                if (saved.isSuccess) {
                    lastModified = file.lastModified()
                    lastSize = file.length()
                    _state.update {
                        it.copy(
                            saving = false,
                            saveError = null,
                            originalText = text,
                            dirty = false,
                            file = file,
                            content = (it.content as? ViewerContent.Text)?.copy(text = text)
                                ?: it.content,
                        )
                    }
                    _events.tryEmit("Saved")
                } else {
                    _state.update {
                        it.copy(
                            saving = false,
                            saveError = "Could not save this file. Your edits are kept.",
                        )
                    }
                }
            }
        }
    }

    private fun encodeForDisk(text: String): ByteArray {
        var value = text.replace("\r\n", "\n").replace('\r', '\n')
        if (hadCrlf) value = value.replace("\n", "\r\n")
        val body = value.toByteArray(Charsets.UTF_8)
        if (!hasBom) return body
        val withBom = ByteArray(body.size + 3)
        withBom[0] = 0xEF.toByte()
        withBom[1] = 0xBB.toByte()
        withBom[2] = 0xBF.toByte()
        body.copyInto(withBom, destinationOffset = 3)
        return withBom
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val parent = file.parentFile ?: error("The file has no parent folder.")
        val temp = File(parent, ".${file.name}.knox-tmp")
        try {
            temp.delete()
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) error("Could not replace the file.")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private data class DecodedText(val text: String, val bom: Boolean, val crlf: Boolean)

    private fun decodeText(file: File): DecodedText {
        val bytes = file.readBytes()
        val bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        val start = if (bom) 3 else 0
        val text = String(bytes, start, bytes.size - start, Charsets.UTF_8)
        return DecodedText(text = text, bom = bom, crlf = text.contains("\r\n"))
    }

    private fun displayPath(path: String): String {
        val normalized = path.replace('\\', '/')
        return when {
            normalized == "/workspace" || normalized == "workspace" -> ""
            normalized.startsWith("/workspace/") -> normalized.removePrefix("/workspace/")
            else -> normalized.trimStart('/')
        }
    }
}
