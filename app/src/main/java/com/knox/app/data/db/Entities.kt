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
