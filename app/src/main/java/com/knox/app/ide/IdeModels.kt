package com.knox.app.ide

import androidx.compose.runtime.Immutable
import com.knox.app.data.prefs.IdeSettings
import com.knox.app.tools.FileDiff
import java.io.File

/** A single diagnostic problem in a file or from a run. */
enum class IdeSeverity { ERROR, WARNING }

@Immutable
data class IdeProblem(
    val filePath: String,
    /** 1-based line. */
    val line: Int,
    /** 1-based column. */
    val column: Int = 1,
    val severity: IdeSeverity,
    val message: String,
    /** JSON, XML, YAML, Merge, Brackets or Build. */
    val source: String,
)

/** Fallback used when there is no project, or for a missing project. */
sealed interface IdeProjectState {
    data object None : IdeProjectState
    data class Ready(
        val title: String,
        val subtitle: String,
        val key: String,
        val rootPath: String,
    ) : IdeProjectState
}

@Immutable
enum class IdeTabMode { TEXT, IMAGE, INFO, DIFF }

@Immutable
data class IdeTab(
    val id: String,
    val mode: IdeTabMode,
    val path: String,
    val name: String,
    val dirty: Boolean = false,
    val missing: Boolean = false,
    val readOnly: Boolean = false,
    val large: Boolean = false,
    /** Non-null when the tab is a diff tab. */
    val diff: FileDiff? = null,
    val diffHeader: String? = null,
    val diffCanOpenFile: Boolean = false,
    val mime: String = "text/plain",
    val infoExtension: String = "",
    val infoSize: Long = 0L,
    val infoBinary: Boolean = false,
    val imageFile: File? = null,
    val staleBanner: Boolean = false,
    val markdownPreview: Boolean = false,
    val lastUsed: Long = 0L,
    val conflict: Boolean = false,
)

@Immutable
data class IdeTreeRow(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val depth: Int,
    val expanded: Boolean = false,
    val gitDecoration: GitTreeDecoration? = null,
    val folderHasChanges: Boolean = false,
    /** Symlinks that point outside the root are shown as plain files. */
    val externalSymlink: Boolean = false,
    /** Last row of a capped directory listing. */
    val moreCount: Int = 0,
) {
    val isMore: Boolean get() = moreCount > 0
}

enum class GitTreeDecoration { MODIFIED, ADDED, DELETED, CONFLICTED, IGNORED }

@Immutable
data class IdeSessionTab(
    val path: String,
    val cursorLine: Int,
    val cursorColumn: Int,
    val scrollX: Int,
    val scrollY: Int,
)

@Immutable
data class IdeProblemsState(
    val activeFileProblems: List<IdeProblem> = emptyList(),
    val buildProblems: Map<String, List<IdeProblem>> = emptyMap(),
    val editorProblems: Map<String, List<IdeProblem>> = emptyMap(),
    val version: Long = 0L,
)

@Immutable
data class IdeUiState(
    val loading: Boolean = true,
    val project: IdeProjectState = IdeProjectState.None,
    val settings: IdeSettings = IdeSettings(),
    val lastOpenedProjectKey: String? = null,
)

/** Project switcher rows. */
@Immutable
data class ChatWorkspaceRow(
    val chatId: Long,
    val title: String,
    val dirName: String,
    val isCurrent: Boolean,
)

@Immutable
data class StandaloneProjectRow(
    val id: Long,
    val name: String,
    val dirName: String,
    val isCurrent: Boolean,
)
