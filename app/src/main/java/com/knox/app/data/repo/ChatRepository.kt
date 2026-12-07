package com.knox.app.data.repo

import android.util.Log
import com.knox.app.data.db.ChatDao
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.MessageDao
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.db.Role
import com.knox.app.data.export.ExportBundle
import com.knox.app.data.export.ExportChat
import com.knox.app.data.export.ExportMessage
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.export.StoredAttachment
import com.knox.app.data.export.attachments
import com.knox.app.data.export.encodeAttachments
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ApiException
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.remote.StreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class ChatRequestParams(
    val provider: ProviderEntity,
    val modelId: String,
    val systemPrompt: String,
    val temperature: Float,
    val maxTokens: Int,
)

class ChatRepository(
    private val chatDao: ChatDao,
    private val messageDao: MessageDao,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val api: ChatApi,
) {

    fun observeChats(): Flow<List<ChatEntity>> = chatDao.observeAll()

    /** Live chat list, filtered by [query] over titles and message text. */
    fun observeChatsFiltered(query: String): Flow<List<ChatEntity>> =
        if (query.isBlank()) chatDao.observeAll() else chatDao.observeSearch(query)

    fun observeMessages(chatId: Long): Flow<List<MessageEntity>> = messageDao.observeByChat(chatId)

    /** Inserts a new chat with a temporary title and returns its id. */
    suspend fun createChatWithTitle(title: String): Long {
        val now = System.currentTimeMillis()
        return chatDao.insert(
            ChatEntity(title = title.ifBlank { "New chat" }, createdAt = now, updatedAt = now),
        )
    }

    suspend fun deleteChat(id: Long) {
        messageDao.deleteByChat(id)
        chatDao.delete(id)
    }

    suspend fun deleteChats(ids: List<Long>) {
        ids.forEach { messageDao.deleteByChat(it) }
        chatDao.deleteByIds(ids)
    }

    suspend fun renameChat(id: Long, title: String) {
        chatDao.rename(id, title.trim().ifBlank { "Untitled" }, System.currentTimeMillis())
    }

    suspend fun addUserMessage(chatId: Long, text: String, attachments: List<StoredAttachment>): Long {
        val count = messageDao.count(chatId)
        val now = System.currentTimeMillis()
        val id = messageDao.insert(
            MessageEntity(
                chatId = chatId,
                role = "user",
                content = text,
                attachmentsJson = encodeAttachments(attachments),
                createdAt = now,
                orderIndex = count,
            ),
        )
        chatDao.touch(chatId, now)
        return id
    }

    suspend fun addAssistantMessage(
        chatId: Long,
        content: String,
        reasoning: String?,
        thinkingMs: Long?,
    ): Long {
        val count = messageDao.count(chatId)
        val now = System.currentTimeMillis()
        val id = messageDao.insert(
            MessageEntity(
                chatId = chatId,
                role = "assistant",
                content = content,
                reasoning = reasoning?.takeIf { it.isNotBlank() },
                thinkingMs = thinkingMs,
                createdAt = now,
                orderIndex = count,
            ),
        )
        chatDao.touch(chatId, now)
        return id
    }

    suspend fun truncateFrom(chatId: Long, orderIndex: Int) {
        messageDao.deleteFrom(chatId, orderIndex)
    }

    suspend fun messageCount(chatId: Long): Int = messageDao.count(chatId)

    /**
     * Providers that rejected `reasoning_effort`. Remembered for the session so
     * later requests skip the parameter instead of failing again.
     */
    private val reasoningUnsupportedProviders = mutableSetOf<Long>()

    fun streamReply(chatId: Long, params: ChatRequestParams): Flow<StreamEvent> = flow {
        val history = messageDao.getByChat(chatId)
        val apiKey = providerRepository.apiKeyOf(params.provider)
        val includeReasoningEffort = params.provider.id !in reasoningUnsupportedProviders
        val injectThinkingInstruction = settingsRepository.needsPromptReasoning(modelKey(params))

        val body = buildRequestBody(
            modelId = params.modelId,
            history = history,
            systemPrompt = params.systemPrompt,
            temperature = params.temperature,
            maxTokens = params.maxTokens,
            includeReasoningEffort = includeReasoningEffort,
            injectThinkingInstruction = injectThinkingInstruction,
        )

        try {
            emitAll(api.streamChat(params.provider.baseUrl, apiKey, body))
        } catch (error: ApiException) {
            val code = error.code
            val parameterError = (code == 400 || code == 422) && mentionsParameterError(error.message.orEmpty())
            if (includeReasoningEffort && parameterError) {
                reasoningUnsupportedProviders.add(params.provider.id)
                val retryBody = buildRequestBody(
                    modelId = params.modelId,
                    history = history,
                    systemPrompt = params.systemPrompt,
                    temperature = params.temperature,
                    maxTokens = params.maxTokens,
                    includeReasoningEffort = false,
                    injectThinkingInstruction = injectThinkingInstruction,
                )
                emitAll(api.streamChat(params.provider.baseUrl, apiKey, retryBody))
            } else {
                throw error
            }
        }
    }

    /** Identifies a provider+model in the session reasoning-effort memory. */
    fun modelKey(params: ChatRequestParams): String = "${params.provider.id}:${params.modelId}"

    private fun mentionsParameterError(message: String): Boolean {
        val text = message.lowercase()
        return text.contains("reasoning_effort") ||
            text.contains("unknown parameter") ||
            text.contains("unsupported parameter") ||
            text.contains("unknown field") ||
            text.contains("unrecognized") ||
            text.contains("not supported") ||
            (text.contains("unknown") && text.contains("param")) ||
            (text.contains("unsupported") && text.contains("param"))
    }

    /**
     * After the first reply, replace the temporary title with a generated one,
     * but only if the user has not renamed the chat in the meantime.
     */
    suspend fun finalizeTitleIfTemporary(chatId: Long) {
        try {
            val chat = chatDao.getById(chatId) ?: return
            val firstUser = messageDao.getByChat(chatId)
                .firstOrNull { Role.from(it.role) == Role.USER } ?: return
            if (chat.title != temporaryTitle(firstUser.content)) return
            val generated = generatedTitle(firstUser.content)
            if (generated != chat.title) {
                chatDao.rename(chatId, generated, System.currentTimeMillis())
            }
        } catch (t: Throwable) {
            Log.e(TAG, "finalizeTitleIfTemporary failed for chat $chatId", t)
        }
    }

    suspend fun exportJson(): String {
        val chats = chatDao.getAll()
        val exportChats = chats.map { chat ->
            val messages = messageDao.getByChat(chat.id)
            ExportChat(
                title = chat.title,
                createdAt = chat.createdAt,
                updatedAt = chat.updatedAt,
                messages = messages.map { message ->
                    ExportMessage(
                        role = message.role,
                        content = message.content,
                        reasoning = message.reasoning,
                        thinkingMs = message.thinkingMs,
                        createdAt = message.createdAt,
                        attachments = message.attachments(),
                    )
                },
            )
        }
        return KnoxJson.encodeToString(
            ExportBundle(exportedAt = System.currentTimeMillis(), chats = exportChats),
        )
    }

    suspend fun importJson(text: String) {
        val bundle = KnoxJson.decodeFromString<ExportBundle>(text)
        bundle.chats.forEach { exportChat ->
            val chatId = chatDao.insert(
                ChatEntity(
                    title = exportChat.title,
                    createdAt = exportChat.createdAt,
                    updatedAt = exportChat.updatedAt,
                ),
            )
            exportChat.messages.forEachIndexed { index, message ->
                messageDao.insert(
                    MessageEntity(
                        chatId = chatId,
                        role = message.role,
                        content = message.content,
                        reasoning = message.reasoning,
                        thinkingMs = message.thinkingMs,
                        attachmentsJson = encodeAttachments(message.attachments),
                        createdAt = message.createdAt,
                        orderIndex = index,
                    ),
                )
            }
        }
    }

    suspend fun deleteAllChats() {
        messageDao.deleteAll()
        chatDao.deleteAll()
    }

    private fun buildRequestBody(
        modelId: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int,
        includeReasoningEffort: Boolean,
        injectThinkingInstruction: Boolean,
    ): String = buildJsonObject {
        put("model", modelId)
        put("stream", true)
        put("temperature", temperature)
        put("max_tokens", maxTokens)
        if (includeReasoningEffort) {
            put("reasoning_effort", "high")
        }
        putJsonArray("messages") {
            val systemContent = buildList {
                if (systemPrompt.isNotBlank()) add(systemPrompt.trim())
                // Only sent for models that did not reason natively last time.
                if (injectThinkingInstruction) add(HIDDEN_THINKING_INSTRUCTION)
            }.joinToString("\n\n")
            if (systemContent.isNotBlank()) {
                addJsonObject {
                    put("role", "system")
                    put("content", systemContent)
                }
            }
            history.forEach { message ->
                val role = message.roleEnum
                if (role == Role.SYSTEM) return@forEach
                val images = message.attachments().filter { it.type == "image" && it.dataUrl.isNotBlank() }
                addJsonObject {
                    put("role", if (role == Role.USER) "user" else "assistant")
                    if (images.isEmpty()) {
                        put("content", message.content)
                    } else {
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "text")
                                put("text", message.content)
                            }
                            images.forEach { image ->
                                addJsonObject {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", image.dataUrl) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }.toString()

    companion object {
        private const val TAG = "ChatRepository"

        /** Hidden instruction appended to every system message; never shown in the UI. */
        private const val HIDDEN_THINKING_INSTRUCTION =
            "Before answering, think step by step inside <think></think> tags, " +
                "then give the final answer after the closing tag."

        /** Temporary title shown until the first reply arrives. */
        fun temporaryTitle(message: String): String =
            singleLine(message).take(40).ifBlank { "New chat" }

        /** Generated title applied after the first reply. */
        fun generatedTitle(message: String): String =
            singleLine(message).take(60).ifBlank { "New chat" }

        private fun singleLine(message: String): String =
            message.replace(Regex("\\s+"), " ").trim()
    }
}