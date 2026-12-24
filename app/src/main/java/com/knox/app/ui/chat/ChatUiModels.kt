package com.knox.app.ui.chat

import androidx.compose.runtime.Immutable
import com.knox.app.data.export.StoredAttachment
import com.knox.app.tools.DiffSummary

@Immutable
data class ToolWebSearchItemUi(
    val title: String,
    val url: String,
    val snippet: String,
)

@Immutable
data class ToolWebSearchUi(
    val abstractText: String,
    val sourceUrl: String,
    val note: String,
    val results: List<ToolWebSearchItemUi>,
)

@Immutable
data class ToolWebFetchUi(
    val title: String,
    val url: String,
    val statusCode: Int,
    val contentType: String,
    val content: String,
    val startIndex: Int,
    val totalChars: Int,
    val truncated: Boolean,
    val note: String,
)

@Immutable
data class ToolStepUi(
    val callId: String,
    val name: String,
    val command: String,
    val status: String,
    val running: Boolean,
    val label: String,
    val path: String,
    /** Stored result row id, used to load the diff payload lazily when expanded. */
    val messageId: Long?,
    val hasMeta: Boolean,
    val diffSummary: DiffSummary?,
    val argsJson: String,
    /** Stored result row creation time (epoch ms); running elapsed starts here. */
    val startedAt: Long?,
    /** Paths named by a present_files call, for skeleton cards while it runs. */
    val presentPaths: List<String>,
    val webSearch: ToolWebSearchUi?,
    val webFetch: ToolWebFetchUi?,
    val argsDescription: String,
    val output: String,
    val alpineMissing: Boolean,
)

@Immutable
data class AssistantEntryUi(
    val id: Long,
    val reasoning: String?,
    val thinkingMs: Long?,
    val content: String,
    val steps: List<ToolStepUi>,
    val notice: TurnNoticeData?,
    val errorKind: String?,
)

/** Immutable UI models mapped off the main thread from Room entities. */
@Immutable
sealed interface ChatRow {
    val key: String
    val contentType: Int

    @Immutable
    data class User(
        val id: Long,
        val content: String,
        val orderIndex: Int,
        val attachments: List<StoredAttachment>,
        /** The notice of a message whose files could not be saved. */
        val notice: TurnNoticeData? = null,
    ) : ChatRow {
        override val key: String get() = "user:$id"
        override val contentType: Int get() = 0
    }

    @Immutable
    data class Turn(
        val firstId: Long?,
        val entries: List<AssistantEntryUi>,
        val joinedAnswer: String,
        val paths: List<String>,
    ) : ChatRow {
        override val key: String get() = "turn:${firstId ?: 0L}"
        override val contentType: Int get() = 1
    }

    @Immutable
    data class Compaction(
        val id: Long,
        val content: String,
        val state: String,
        val tokensBefore: Long?,
        val completionTokens: Int?,
        val notice: TurnNoticeData?,
        val errorMessage: String?,
        val errorDetails: String?,
    ) : ChatRow {
        override val key: String get() = "compaction:$id"
        override val contentType: Int get() = 2
    }
}
