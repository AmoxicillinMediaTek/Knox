package com.knox.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Message author role. Stored in Room as a lower-case string. */
enum class Role {
    USER,
    ASSISTANT,
    SYSTEM;

    companion object {
        fun from(raw: String): Role = when (raw.lowercase()) {
            "user" -> USER
            "assistant" -> ASSISTANT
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
) {
    val roleEnum: Role get() = Role.from(role)
}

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
)
