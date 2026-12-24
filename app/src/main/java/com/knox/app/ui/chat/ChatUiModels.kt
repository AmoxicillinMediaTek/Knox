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

    /**
     * One round of a turn: the thinking, the answer and the tool rows of one
     * request. Every round is its own item of the chat list, so a turn with
     * many rounds does not lag.
     */
    @Immutable
    data class Round(
        val turnId: Long,
        val index: Int,
        val entry: AssistantEntryUi,
    ) : ChatRow {
        override val key: String get() = "round:$turnId:$index"
        override val contentType: Int get() = 7
    }

    /**
     * The end of a turn: the notices of the rounds, the action row and the
     * files. It is always the last item of the turn.
     */
    @Immutable
    data class TurnEnd(
        val turnId: Long,
        /** The rounds that have a notice. */
        val notices: List<AssistantEntryUi>,
        val joinedAnswer: String,
        val paths: List<String>,
        /** The files of a present_files call that is still running. */
        val skeletonPaths: List<String>,
    ) : ChatRow {
        override val key: String get() = "turn-end:$turnId"
        override val contentType: Int get() = 8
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
