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
import com.knox.app.data.prefs.ModelEffort
import com.knox.app.data.prefs.ThinkingMode
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ApiException
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.remote.RequestLog
import com.knox.app.data.remote.StreamEvent
import com.knox.app.data.remote.ToolCallAccumulator
import com.knox.app.tools.toolDefinitions
import com.knox.app.workspace.WorkspaceManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

data class ChatRequestParams(
    val provider: ProviderEntity,
    val modelId: String,
    val systemPrompt: String,
    val temperature: Float,
    val maxTokens: Int?,
    val effort: ModelEffort = ModelEffort.DEFAULT,
    val sendThinking: ThinkingMode = ThinkingMode.AUTO,
    val enableTools: Boolean = true,
    val allowToolsFallback: Boolean = true,
)

class ChatRepository(
    private val chatDao: ChatDao,
    private val messageDao: MessageDao,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val workspaceManager: WorkspaceManager,
    private val api: ChatApi,
) {

    fun observeChats(): Flow<List<ChatEntity>> = chatDao.observeAll()

    fun observeChatsFiltered(query: String): Flow<List<ChatEntity>> =
        if (query.isBlank()) chatDao.observeAll() else chatDao.observeSearch(query)

    fun observeMessages(chatId: Long): Flow<List<MessageEntity>> = messageDao.observeByChat(chatId)

    /** Inserts a new chat with a temporary title and its workspace folder. */
    suspend fun createChatWithTitle(title: String): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insert(ChatEntity(title = title.ifBlank { "New chat" }, createdAt = now, updatedAt = now))
        val dirName = workspaceManager.ensureWorkspace(id, title.ifBlank { "New chat" }, "")?.name
            ?: workspaceManager.dirNameFor(title.ifBlank { "New chat" }, id)
        chatDao.setWorkspaceDirName(id, dirName)
        return id
    }

    suspend fun deleteChat(id: Long) {
        val chat = chatDao.getById(id)
        messageDao.deleteByChat(id)
        chatDao.delete(id)
        chat?.workspaceDirName?.let { workspaceManager.delete(it) }
    }

    suspend fun deleteChats(ids: List<Long>) {
        ids.forEach { id ->
            val chat = chatDao.getById(id)
            messageDao.deleteByChat(id)
            chat?.workspaceDirName?.let { workspaceManager.delete(it) }
        }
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
        toolCallsJson: String? = null,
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
                toolCallsJson = toolCallsJson,
                createdAt = now,
                orderIndex = count,
            ),
        )
        chatDao.touch(chatId, now)
        return id
    }

    suspend fun addToolMessage(
        chatId: Long,
        callId: String,
        name: String,
        argsJson: String,
        status: String,
        output: String,
    ): Long {
        val existing = messageDao.findTool(chatId, callId)
        if (existing != null) {
            messageDao.updateTool(existing.id, output, status)
            return existing.id
        }
        val count = messageDao.count(chatId)
        val now = System.currentTimeMillis()
        val id = messageDao.insert(
            MessageEntity(
                chatId = chatId,
                role = "tool",
                content = output,
                toolCallId = callId,
                toolName = name,
                toolArgsJson = argsJson,
                toolStatus = status,
                createdAt = now,
                orderIndex = count,
            ),
        )
        chatDao.touch(chatId, now)
        return id
    }

    suspend fun updateToolMessage(id: Long, content: String, status: String) =
        messageDao.updateTool(id, content, status)

    suspend fun truncateFrom(chatId: Long, orderIndex: Int) = messageDao.deleteFrom(chatId, orderIndex)

    suspend fun messageCount(chatId: Long): Int = messageDao.count(chatId)

    /** Ensures and returns the chat's workspace folder, saving its name if new. */
    suspend fun workspaceFor(chatId: Long): File? {
        val chat = chatDao.getById(chatId) ?: return null
        val dir = workspaceManager.ensureWorkspace(chat.id, chat.title, chat.workspaceDirName) ?: return null
        if (chat.workspaceDirName.isBlank()) chatDao.setWorkspaceDirName(chat.id, dir.name)
        return dir
    }

    /**
     * Providers that rejected `reasoning_effort`. Remembered for the session so
     * later requests skip the parameter instead of failing again.
     */
    private val reasoningUnsupportedProviders = mutableSetOf<Long>()

    /** Provider+model keys that rejected `tools`, remembered for the session. */
    private val toolsUnsupportedModels = mutableSetOf<String>()

    /** Provider+model keys that rejected `parallel_tool_calls`, remembered for the session. */
    private val parallelUnsupportedModels = mutableSetOf<String>()

    /** Provider+model keys that rejected `reasoning_content`, remembered for the session. */
    private val reasoningContentUnsupportedModels = mutableSetOf<String>()

    fun modelKey(params: ChatRequestParams): String = "${params.provider.id}:${params.modelId}"

    fun streamReply(chatId: Long, params: ChatRequestParams): Flow<StreamEvent> = flow {
        val history = messageDao.getByChat(chatId)
        val apiKey = providerRepository.apiKeyOf(params.provider)
        val key = modelKey(params)
        var includeReasoningEffort = params.effort != ModelEffort.DEFAULT &&
            params.provider.id !in reasoningUnsupportedProviders
        var includeTools = params.enableTools && key !in toolsUnsupportedModels
        var includeParallel = params.enableTools && key !in parallelUnsupportedModels
        var includeReasoningHistory = when (params.sendThinking) {
            ThinkingMode.ON -> true
            ThinkingMode.OFF -> false
            ThinkingMode.AUTO -> history.any { it.roleEnum == Role.TOOL || (it.roleEnum == Role.ASSISTANT && !it.toolCallsJson.isNullOrBlank()) }
        } && key !in reasoningContentUnsupportedModels
        var thinkingRetried = false
        var attempts = 0

        if (params.enableTools && key in toolsUnsupportedModels) {
            emit(StreamEvent.ToolsUnsupported)
        }

        while (true) {
            val body = buildRequestBody(
                modelId = params.modelId,
                history = history,
                systemPrompt = params.systemPrompt,
                temperature = params.temperature,
                maxTokens = params.maxTokens,
                reasoningEffort = if (includeReasoningEffort) params.effort.apiValue else null,
                includeReasoningHistory = includeReasoningHistory,
                includeTools = includeTools,
                includeParallel = includeParallel,
                injectThinkingInstruction = params.effort != ModelEffort.NONE &&
                    settingsRepository.needsPromptReasoning(key),
            )
            try {
                emitAll(
                    api.streamChat(
                        baseUrl = params.provider.baseUrl,
                        apiKey = apiKey,
                        requestJson = body,
                        meta = RequestLog.RequestMeta(
                            effort = params.effort.name.lowercase(),
                            sendThinking = params.sendThinking.name.lowercase(),
                        ),
                    ),
                )
                return@flow
            } catch (error: ApiException) {
                attempts++
                val code = error.code
                val message = error.message.orEmpty()
                val parameterError = code == 400 || code == 422
                if (attempts <= 4 && parameterError && params.allowToolsFallback && includeTools && mentionsToolsError(message)) {
                    includeTools = false
                    toolsUnsupportedModels.add(key)
                    RequestLog.noteToolsRetry()
                    emit(StreamEvent.ToolsUnsupported)
                    continue
                }
                if (parameterError && includeParallel && mentionsParallelError(message)) {
                    includeParallel = false
                    parallelUnsupportedModels.add(key)
                    RequestLog.noteParallelRetry()
                    continue
                }
                if (attempts <= 4 && parameterError && includeReasoningEffort && mentionsParameterError(message)) {
                    includeReasoningEffort = false
                    reasoningUnsupportedProviders.add(params.provider.id)
                    RequestLog.noteReasoningRetry()
                    continue
                }
                if (parameterError && includeReasoningHistory && !thinkingRetried && mentionsReasoningContentError(message)) {
                    includeReasoningHistory = false
                    thinkingRetried = true
                    reasoningContentUnsupportedModels.add(key)
                    RequestLog.noteThinkingRetry()
                    continue
                }
                throw error
            }
        }
    }

    private fun mentionsToolsError(message: String): Boolean {
        val text = message.lowercase()
        // "parallel_tool_calls" contains "tool", but the tool list itself is fine.
        if (text.contains("parallel")) return false
        val mentionsTool = text.contains("tool") || text.contains("function") || text.contains("tool_choice")
        val rejects = text.contains("unsupported") || text.contains("not support") ||
            text.contains("does not support") || text.contains("not allowed") ||
            text.contains("not permitted") || text.contains("unknown parameter") ||
            text.contains("unknown field")
        return mentionsTool && rejects
    }

    private fun mentionsParallelError(message: String): Boolean {
        val text = message.lowercase()
        if (text.contains("reasoning")) return false
        if (text.contains("tool") && !text.contains("parallel")) return false
        return text.contains("parallel_tool_calls") ||
            text.contains("parallel tool") ||
            text.contains("unknown parameter") ||
            text.contains("unsupported parameter") ||
            text.contains("unrecognized") ||
            text.contains("extra inputs") ||
            text.contains("extra_forbidden")
    }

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

    private fun mentionsReasoningContentError(message: String): Boolean {
        val text = message.lowercase()
        return text.contains("reasoning_content") ||
            text.contains("unknown field") ||
            text.contains("extra inputs") ||
            text.contains("extra_forbidden") ||
            (text.contains("unknown") && text.contains("reasoning"))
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
                        toolCallsJson = message.toolCallsJson,
                        toolCallId = message.toolCallId,
                        toolName = message.toolName,
                        toolArgsJson = message.toolArgsJson,
                        toolStatus = message.toolStatus,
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
            val dirName = workspaceManager.ensureWorkspace(chatId, exportChat.title, "")?.name
            if (dirName != null) chatDao.setWorkspaceDirName(chatId, dirName)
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
                        toolCallsJson = message.toolCallsJson,
                        toolCallId = message.toolCallId,
                        toolName = message.toolName,
                        toolArgsJson = message.toolArgsJson,
                        toolStatus = message.toolStatus,
                    ),
                )
            }
        }
    }

    suspend fun deleteAllChats() {
        messageDao.deleteAll()
        chatDao.deleteAll()
        workspaceManager.deleteAll()
    }

    // ------------------------------------------------------------ request body

    private data class ToolCall(val id: String, val name: String, val arguments: String)

    private fun buildRequestBody(
        modelId: String,
        history: List<MessageEntity>,
        systemPrompt: String,
        temperature: Float,
        maxTokens: Int?,
        reasoningEffort: String?,
        includeReasoningHistory: Boolean,
        includeTools: Boolean,
        includeParallel: Boolean,
        injectThinkingInstruction: Boolean,
    ): String {
        val messages = mutableListOf<JsonObject>()
        val pendingToolCalls = mutableListOf<String>()

        fun flushPending() {
            for (callId in pendingToolCalls) {
                messages.add(
                    buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", callId)
                        put("content", "Cancelled by user")
                    },
                )
            }
            pendingToolCalls.clear()
        }

        val systemContent = buildList {
            if (systemPrompt.isNotBlank()) add(systemPrompt.trim())
            if (injectThinkingInstruction) add(HIDDEN_THINKING_INSTRUCTION)
            if (includeTools) add(HIDDEN_TOOLS_INSTRUCTION)
        }.joinToString("\n\n")
        if (systemContent.isNotBlank()) {
            messages.add(
                buildJsonObject {
                    put("role", "system")
                    put("content", systemContent)
                },
            )
        }

        for (message in history) {
            when (message.roleEnum) {
                Role.SYSTEM -> Unit

                Role.USER -> {
                    flushPending()
                    messages.add(userMessageJson(message))
                }

                Role.ASSISTANT -> {
                    flushPending()
                    val calls = parseToolCalls(message.toolCallsJson)
                    messages.add(assistantMessageJson(message, calls, includeReasoningHistory))
                    calls.forEach { pendingToolCalls.add(it.id) }
                }

                Role.TOOL -> {
                    messages.add(toolMessageJson(message))
                    message.toolCallId?.let { pendingToolCalls.remove(it) }
                }
            }
        }
        flushPending()

        return buildJsonObject {
            put("model", modelId)
            put("stream", true)
            put("temperature", temperature)
            if (maxTokens != null) put("max_tokens", maxTokens)
            reasoningEffort?.let { put("reasoning_effort", it) }
            if (includeTools) {
                put("tools", toolDefinitions())
                put("tool_choice", "auto")
                if (includeParallel) put("parallel_tool_calls", false)
            }
            putJsonArray("messages") { messages.forEach { add(it) } }
        }.toString()
    }

    private fun userMessageJson(message: MessageEntity): JsonObject = buildJsonObject {
        put("role", "user")
        val images = message.attachments().filter { it.type == "image" && it.dataUrl.isNotBlank() }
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

    private fun assistantMessageJson(
        message: MessageEntity,
        calls: List<ToolCall>,
        includeReasoningHistory: Boolean,
    ): JsonObject = buildJsonObject {
        put("role", "assistant")
        if (includeReasoningHistory && !message.reasoning.isNullOrBlank()) {
            put("reasoning_content", message.reasoning)
        }
        if (calls.isEmpty()) {
            put("content", message.content)
        } else {
            if (message.content.isNotBlank()) {
                put("content", message.content)
            }
            putJsonArray("tool_calls") {
                calls.forEach { call ->
                    addJsonObject {
                        put("id", call.id)
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", call.name)
                            put("arguments", sanitizeArguments(call.arguments))
                        }
                    }
                }
            }
        }
    }

    private fun toolMessageJson(message: MessageEntity): JsonObject = buildJsonObject {
        put("role", "tool")
        put("tool_call_id", message.toolCallId ?: "")
        put("content", message.content)
    }

    private fun parseToolCalls(text: String?): List<ToolCall> {
        if (text.isNullOrBlank()) return emptyList()
        val array = runCatching { KnoxJson.parseToJsonElement(text) as? JsonArray }
            .getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"].asString() ?: return@mapNotNull null
            val function = obj["function"] as? JsonObject
            ToolCall(
                id = id,
                name = function?.get("name").asString() ?: "",
                arguments = function?.get("arguments").asString() ?: "",
            )
        }
    }

    /** The provider must never receive blank or invalid JSON arguments back. */
    private fun sanitizeArguments(raw: String): String {
        val cleaned = ToolCallAccumulator.stripJsonFences(raw)
        if (cleaned.isBlank()) return "{}"
        val element = runCatching { KnoxJson.parseToJsonElement(cleaned) }.getOrNull()
        return when (element) {
            is JsonObject -> cleaned
            is JsonPrimitive -> {
                if (element.isString) {
                    val inner = runCatching {
                        KnoxJson.parseToJsonElement(ToolCallAccumulator.stripJsonFences(element.content))
                    }.getOrNull()
                    if (inner is JsonObject) inner.toString() else "{}"
                } else {
                    "{}"
                }
            }

            else -> "{}"
        }
    }

    private fun JsonElement?.asString(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    companion object {
        private const val TAG = "ChatRepository"

        private const val HIDDEN_THINKING_INSTRUCTION =
            "Before answering, think step by step inside  thinking</think> tags, " +
                "then give the final answer after the closing tag."

        private const val HIDDEN_TOOLS_INSTRUCTION =
            "You can use tools: bash, read, write, edit and present_files. Your workspace is /workspace in bash, " +
                "and the root of the file tools (use relative paths there). You cannot access anything outside it, " +
                "and `cd` outside /workspace is blocked. Bash runs in Alpine Linux (musl, busybox ash; bash, python3 " +
                "and so on are not installed by default, use `apk add <pkg>`; the network is available). Each bash " +
                "call starts a new shell in /workspace, so chain steps with &&. Prefer read, write and edit for file " +
                "changes. When you produce a file the user should receive, write it and then call present_files with " +
                "its path; do not paste the full file in your answer. Call one tool at a time and wait for its " +
                "result before the next call. Always include all required arguments."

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
