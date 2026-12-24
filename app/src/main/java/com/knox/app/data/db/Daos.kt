package com.knox.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chats ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ChatEntity>>

    @Query(
        """
        SELECT * FROM chats
        WHERE title LIKE '%' || :query || '%'
           OR id IN (
                SELECT chatId FROM messages
                WHERE content LIKE '%' || :query || '%'
                   OR reasoning LIKE '%' || :query || '%'
           )
        ORDER BY updatedAt DESC
        """,
    )
    fun observeSearch(query: String): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chats ORDER BY updatedAt DESC")
    suspend fun getAll(): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE id = :id")
    suspend fun getById(id: Long): ChatEntity?

    @Insert
    suspend fun insert(chat: ChatEntity): Long

    @Query("UPDATE chats SET title = :title, titleSource = 'user', updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: Long, title: String, updatedAt: Long)

    /**
     * Writes the generated title only while the chat still carries the
     * temporary one, so a rename by the user always wins. updatedAt is left
     * alone, so the chat keeps its place in the sidebar.
     */
    @Query("UPDATE chats SET title = :title, titleSource = 'ai' WHERE id = :id AND titleSource = 'temp'")
    suspend fun applyAiTitle(id: Long, title: String): Int

    @Query("UPDATE chats SET workspaceDirName = :name WHERE id = :id")
    suspend fun setWorkspaceDirName(id: Long, name: String)

    @Query("UPDATE chats SET projectId = :projectId WHERE id = :id")
    suspend fun setProjectId(id: Long, projectId: Long?)

    @Query("SELECT * FROM chats WHERE projectId = :projectId ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latestForProject(projectId: Long): ChatEntity?

    /** Every chat that is bound to a standalone project. */
    @Query("SELECT * FROM chats WHERE projectId = :projectId ORDER BY updatedAt DESC")
    suspend fun chatsForProject(projectId: Long): List<ChatEntity>

    @Query("UPDATE chats SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM chats WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM chats")
    suspend fun deleteAll()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY orderIndex ASC")
    fun observeByChat(chatId: Long): Flow<List<MessageEntity>>

    /**
     * The chat list projection: every column except the heavy toolMetaJson,
     * plus a [MessageListRow.hasMeta] flag. Keeps diff payloads out of the list.
     */
    @Query(
        """
        SELECT id, chatId, role, content, reasoning, thinkingMs, attachmentsJson, createdAt, orderIndex,
            toolCallsJson, toolCallId, toolName, toolArgsJson, toolStatus, kind, compactionState,
            tokensBefore, promptTokens, completionTokens, errorKind, errorMessage, errorDetails,
            toolMetaSummary, (toolMetaJson IS NOT NULL AND toolMetaJson != '') AS hasMeta
        FROM messages WHERE chatId = :chatId ORDER BY orderIndex ASC
        """,
    )
    fun observeByChatForUi(chatId: Long): Flow<List<MessageListRow>>

    @Query("SELECT toolMetaJson FROM messages WHERE id = :id")
    suspend fun getToolMeta(id: Long): String?

    @Query("UPDATE messages SET toolMetaSummary = :summary WHERE id = :id")
    suspend fun updateToolMetaSummary(id: Long, summary: String?)

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY orderIndex ASC")
    suspend fun getByChat(chatId: Long): List<MessageEntity>

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Update
    suspend fun update(message: MessageEntity)

    @Query("DELETE FROM messages WHERE chatId = :chatId AND orderIndex >= :fromIndex")
    suspend fun deleteFrom(chatId: Long, fromIndex: Int)

    @Query("DELETE FROM messages WHERE chatId = :chatId AND orderIndex > :index")
    suspend fun deleteAfter(chatId: Long, index: Int)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE messages SET compactionState = 'failed' WHERE compactionState = 'running'")
    suspend fun failRunningCompactions()

    /** Writes the final state of the files of a message. */
    @Query("UPDATE messages SET attachmentsJson = :attachmentsJson WHERE id = :id")
    suspend fun updateAttachments(id: Long, attachmentsJson: String?)

    /** Removes the error of a message. */
    @Query("UPDATE messages SET errorKind = NULL, errorMessage = NULL, errorDetails = NULL WHERE id = :id")
    suspend fun clearError(id: Long)

    /** Every message whose files are still being saved. */
    @Query("SELECT * FROM messages WHERE attachmentsJson LIKE '%\"saving\"%'")
    suspend fun messagesWithSavingAttachments(): List<MessageEntity>

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun updateStreamingContent(id: Long, content: String)

    @Query("UPDATE messages SET reasoning = :reasoning WHERE id = :id")
    suspend fun updateStreamingReasoning(id: Long, reasoning: String?)

    @Query("UPDATE messages SET thinkingMs = :thinkingMs WHERE id = :id")
    suspend fun updateStreamingThinking(id: Long, thinkingMs: Long?)

    @Query(
        """
        UPDATE messages SET content = :content, reasoning = :reasoning, thinkingMs = :thinkingMs,
            toolCallsJson = :toolCallsJson, promptTokens = :promptTokens, completionTokens = :completionTokens
        WHERE id = :id
        """,
    )
    suspend fun finalizeAssistantRow(
        id: Long,
        content: String,
        reasoning: String?,
        thinkingMs: Long?,
        toolCallsJson: String?,
        promptTokens: Int?,
        completionTokens: Int?,
    )

    @Query(
        "UPDATE messages SET errorKind = :kind, errorMessage = :message, errorDetails = :details WHERE id = :id",
    )
    suspend fun setError(id: Long, kind: String, message: String, details: String)

    @Query(
        """
        UPDATE messages SET compactionState = :state, content = :content,
            completionTokens = :completionTokens,
            errorKind = :errorKind, errorMessage = :errorMessage, errorDetails = :errorDetails
        WHERE id = :id
        """,
    )
    suspend fun updateCompaction(
        id: Long,
        state: String,
        content: String,
        completionTokens: Int?,
        errorKind: String?,
        errorMessage: String?,
        errorDetails: String?,
    )

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteByChat(chatId: Long)

    @Query("DELETE FROM messages")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM messages WHERE chatId = :chatId")
    suspend fun count(chatId: Long): Int

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND toolCallId = :callId LIMIT 1")
    suspend fun findTool(chatId: Long, callId: String): MessageEntity?

    @Query(
        "UPDATE messages SET content = :content, toolStatus = :status, " +
            "toolMetaJson = COALESCE(:meta, toolMetaJson) WHERE id = :id",
    )
    suspend fun updateTool(id: Long, content: String, status: String, meta: String?)

    /** Marks the last assistant row of a turn as stopped by the user. */
    @Query(
        "UPDATE messages SET errorKind = 'interrupted', errorMessage = :message, " +
            "errorDetails = NULL WHERE id = :id",
    )
    suspend fun setInterrupted(id: Long, message: String?)

    @Query("SELECT * FROM messages WHERE content LIKE '%' || :query || '%' OR reasoning LIKE '%' || :query || '%'")
    suspend fun search(query: String): List<MessageEntity>

    @Query("SELECT * FROM messages")
    suspend fun getAll(): List<MessageEntity>
}

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers ORDER BY createdAt ASC")
    suspend fun getAll(): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun getById(id: Long): ProviderEntity?

    @Insert
    suspend fun insert(provider: ProviderEntity): Long

    @Update
    suspend fun update(provider: ProviderEntity)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY modelId ASC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE enabled = 1 ORDER BY modelId ASC")
    fun observeEnabled(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE providerId = :providerId ORDER BY modelId ASC")
    fun observeByProvider(providerId: Long): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE providerId = :providerId ORDER BY modelId ASC")
    suspend fun getByProvider(providerId: Long): List<ModelEntity>

    @Insert
    suspend fun insertAll(models: List<ModelEntity>)

    @Insert
    suspend fun insert(model: ModelEntity): Long

    @Query("SELECT * FROM models WHERE providerId = :providerId AND modelId = :modelId LIMIT 1")
    suspend fun find(providerId: Long, modelId: String): ModelEntity?

    @Query("UPDATE models SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE models SET enabled = :enabled WHERE id IN (:ids)")
    suspend fun setEnabledBatch(ids: List<Long>, enabled: Boolean)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM models WHERE providerId = :providerId AND isCustom = 0")
    suspend fun deleteNonCustomByProvider(providerId: Long)

    @Query("DELETE FROM models WHERE isCustom = 0")
    suspend fun deleteAllNonCustom()

    @Query("DELETE FROM models WHERE providerId = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    @Query("DELETE FROM models")
    suspend fun deleteAll()
}

@Dao
interface LocalModelDao {
    @Query("SELECT * FROM local_models ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LocalModelEntity?

    @Query("SELECT * FROM local_models")
    suspend fun getAll(): List<LocalModelEntity>

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<LocalModelEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: LocalModelEntity)

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM local_models WHERE sourceUrl = :sourceUrl LIMIT 1")
    suspend fun findBySourceUrl(sourceUrl: String): LocalModelEntity?

    @Query("SELECT * FROM local_models WHERE fileName = :fileName AND sizeBytes = :size LIMIT 1")
    suspend fun findDuplicate(fileName: String, size: Long): LocalModelEntity?
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY lastOpenedAt DESC")
    suspend fun getAll(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun getById(id: Long): ProjectEntity?

    @Query("SELECT * FROM projects WHERE dirName = :dirName LIMIT 1")
    suspend fun getByDirName(dirName: String): ProjectEntity?

    @Insert
    suspend fun insert(project: ProjectEntity): Long

    @Update
    suspend fun update(project: ProjectEntity)

    @Query("UPDATE projects SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE projects SET lastOpenedAt = :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface RunConfigDao {
    @Query("SELECT * FROM run_configs WHERE projectKey = :projectKey ORDER BY sortOrder ASC, id ASC")
    fun observeByProject(projectKey: String): Flow<List<RunConfigEntity>>

    @Query("SELECT * FROM run_configs WHERE projectKey = :projectKey ORDER BY sortOrder ASC, id ASC")
    suspend fun getByProject(projectKey: String): List<RunConfigEntity>

    @Query("SELECT * FROM run_configs WHERE id = :id")
    suspend fun getById(id: Long): RunConfigEntity?

    @Insert
    suspend fun insert(config: RunConfigEntity): Long

    @Update
    suspend fun update(config: RunConfigEntity)

    @Query("DELETE FROM run_configs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM run_configs WHERE projectKey = :projectKey")
    suspend fun deleteByProject(projectKey: String)
}

@Dao
interface SkillDao {
    @Query("SELECT * FROM skills ORDER BY name ASC")
    fun observeAll(): Flow<List<SkillEntity>>

    @Query("SELECT * FROM skills ORDER BY name ASC")
    suspend fun getAll(): List<SkillEntity>

    @Query("SELECT * FROM skills WHERE name = :name")
    suspend fun getByName(name: String): SkillEntity?

    @Query("SELECT * FROM skills WHERE enabled = 1 ORDER BY name ASC")
    suspend fun getEnabled(): List<SkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skill: SkillEntity)

    @Query("UPDATE skills SET enabled = :enabled, updatedAt = :updatedAt WHERE name = :name")
    suspend fun setEnabled(name: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM skills WHERE name = :name")
    suspend fun deleteByName(name: String)
}
