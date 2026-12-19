package com.knox.app.ide.git

import androidx.compose.runtime.Immutable
import com.knox.app.tools.FileDiff

/** One changed path, status letter used by the Git UI. */
@Immutable
data class GitChange(
    val path: String,
    /** M, A, D, R, U or ! (conflict). */
    val status: Char,
    val oldPath: String? = null,
)

@Immutable
data class GitStatusUi(
    val isRepository: Boolean = false,
    val branch: String? = null,
    val detached: Boolean = false,
    val ahead: Int = 0,
    val behind: Int = 0,
    val staged: List<GitChange> = emptyList(),
    val unstaged: List<GitChange> = emptyList(),
    val conflicts: List<GitChange> = emptyList(),
    val merging: Boolean = false,
    val truncated: Boolean = false,
)

@Immutable
data class GitBranchUi(
    val name: String,
    val refName: String,
    val current: Boolean,
    val remote: Boolean,
    val ahead: Int = 0,
    val behind: Int = 0,
)

@Immutable
data class GitCommitUi(
    val hash: String,
    val shortHash: String,
    val author: String,
    val timeMillis: Long,
    val subject: String,
    val message: String,
)

@Immutable
data class GitCommitFile(
    val path: String,
    val oldPath: String? = null,
    val status: Char,
)

@Immutable
data class GitDiffUi(
    val path: String,
    val header: String,
    val diff: FileDiff,
    val canOpenFile: Boolean,
)

@Immutable
data class GitProgress(
    val task: String,
    val fraction: Float? = null,
)

@Immutable
data class GitErrorUi(
    val message: String,
    val details: String,
)

@Immutable
data class GitCloneState(
    val running: Boolean = false,
    val task: String = "Cloning…",
    val fraction: Float? = null,
    val error: GitErrorUi? = null,
    val projectId: Long? = null,
)
@Immutable
data class GitStashUi(
    val index: Int,
    val message: String,
    val timeMillis: Long,
)

@Immutable
data class GitRemoteUi(
    val name: String,
    val url: String,
)

/** A user-facing Git failure raised by an operation (already readable). */
class GitMessageException(message: String) : Exception(message)

/** No remote is configured; the UI opens the Git settings sheet on Remotes. */
class GitNoRemoteException : Exception("No remote configured")

/** Identity is required before the first commit. */
class GitIdentityRequiredException : Exception("Git identity is required")
