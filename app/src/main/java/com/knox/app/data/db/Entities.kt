package com.knox.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Message author role. Stored in Room as a lower-case string. */
enum class Role {
    USER,
    ASSISTANT,
    SYSTEM,
    TOOL;

    companion object {
        fun from(raw: String): Role = when (raw.lowercase()) {
            "user" -> USER
            "assistant" -> ASSISTANT
            "tool" -> TOOL
            else -> SYSTEM
        }
    }
}

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "") val workspaceDirName: String = "",
    /** When set, the chat's workspace is this standalone IDE project folder. */
    val projectId: Long? = null,
    /**
     * Who wrote the title: "temp" while the first title is still the fallback,
     * "ai" after the model named the chat, "user" after a rename or an import.
     */
    @ColumnInfo(defaultValue = "user") val titleSource: String = "user",
)

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val dirName: String,
    val createdAt: Long,
    val lastOpenedAt: Long,
)

@Entity(tableName = "run_configs", indices = [Index("projectKey")])
data class RunConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectKey: String,
    val name: String,
    val templateType: String,
    val command: String,
    val workingDir: String = ".",
    val envJson: String = "[]",
    val timeoutSeconds: Int = 600,
    val saveAllBeforeRun: Boolean = true,
    val parseProblems: Boolean = true,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "messages",
    indices = [Index("chatId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chatId: Long,
    val role: String,
    val content: String,
    val reasoning: String? = null,
    val thinkingMs: Long? = null,
    val attachmentsJson: String? = null,
    val createdAt: Long,
    val orderIndex: Int,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolArgsJson: String? = null,
    val toolStatus: String? = null,
    /** null for normal rows, "compaction" for the context summary marker. */
    val kind: String? = null,
    /** running / done / failed for compaction rows. */
    val compactionState: String? = null,
    /** Context size before the compaction started. */
    val tokensBefore: Long? = null,
    /** Real prompt usage reported by the provider. */
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    /** Inline generation error stored on the assistant row that carries it. */
    val errorKind: String? = null,
    val errorMessage: String? = null,
    val errorDetails: String? = null,
    /** UI-only write/edit diff JSON; never sent to a provider or estimator. */
    val toolMetaJson: String? = null,
    /** Header-only summary of [toolMetaJson] so collapsed rows decode nothing. */
    val toolMetaSummary: String? = null,
) {
    val roleEnum: Role get() = Role.from(role)
}

/**
 * The chat message list without the heavy [MessageEntity.toolMetaJson] payload.
 * Mapped by Room from an explicit column list; [hasMeta] tells the UI whether a
 * diff can be loaded lazily for this row.
 */
data class MessageListRow(
    val id: Long,
    val chatId: Long,
    val role: String,
    val content: String,
    val reasoning: String?,
    val thinkingMs: Long?,
    val attachmentsJson: String?,
    val createdAt: Long,
    val orderIndex: Int,
    val toolCallsJson: String?,
    val toolCallId: String?,
    val toolName: String?,
    val toolArgsJson: String?,
    val toolStatus: String?,
    val kind: String?,
    val compactionState: String?,
    val tokensBefore: Long?,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val errorKind: String?,
    val errorMessage: String?,
    val errorDetails: String?,
    val toolMetaSummary: String?,
    val hasMeta: Boolean,
) {
    val roleEnum: Role get() = Role.from(role)
}

/**
 * A row that only carries a notice (a request error or a user interruption).
 * It has no content, reasoning, tool calls or diff, so it is never sent to the
 * provider and is skipped by compaction and the context estimator.
 */
fun MessageEntity.isCarrier(): Boolean =
    roleEnum == Role.ASSISTANT &&
        content.isBlank() &&
        reasoning.isNullOrBlank() &&
        toolCallsJson.isNullOrBlank() &&
        toolMetaJson.isNullOrBlank()

/** Same rule as [MessageEntity.isCarrier] for the lightweight list row. */
fun MessageListRow.isCarrier(): Boolean =
    roleEnum == Role.ASSISTANT &&
        content.isBlank() &&
        reasoning.isNullOrBlank() &&
        toolCallsJson.isNullOrBlank() &&
        !hasMeta

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val encryptedApiKey: String = "",
    val createdAt: Long,
)

@Entity(
    tableName = "models",
    indices = [Index("providerId")],
)
data class ModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: Long,
    val modelId: String,
    val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val isCustom: Boolean = false,
    val contextLength: Long? = null,
    val supportsVision: Boolean? = null,
    val supportsReasoning: Boolean? = null,
    val supportsTools: Boolean? = null,
)

@Entity(tableName = "local_models", indices = [Index("addedAt")])
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sourceType: String,
    val sourceUrl: String? = null,
    val architecture: String = "",
    val quantization: String = "GGUF",
    val sizeLabel: String = "",
    val trainCtx: Long = 0L,
    val nCtx: Int = 4096,
    val hasChatTemplate: Boolean = false,
    val isInstruct: Boolean = true,
    val status: String = "importing",
    val addedAt: Long,
    val generalName: String = "",
    val blockCount: Long = 0L,
    val embeddingLength: Long = 0L,
    val headCount: Long = 0L,
    val headCountKv: Long = 0L,
    val chatTemplate: String = "",
    val etag: String? = null,
    val errorMessage: String? = null,
)

/**
 * A skill the user installed. The built-in skill is not a row: it lives in
 * the assets and is never listed here.
 */
@Entity(tableName = "skills")
data class SkillEntity(
    @PrimaryKey val name: String,
    val description: String = "",
    val sourceRepo: String = "",
    val sourceRef: String? = null,
    val sourcePath: String? = null,
    val contentHash: String = "",
    val sizeBytes: Long = 0L,
    val fileCount: Int = 0,
    val hasScripts: Boolean = false,
    val enabled: Boolean = true,
    val installedAt: Long = 0L,
    val updatedAt: Long = 0L,
)
