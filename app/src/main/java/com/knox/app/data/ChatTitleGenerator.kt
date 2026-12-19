package com.knox.app.data

import android.util.Log
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ApiException
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.util.ThinkingParser
import com.knox.app.util.TitleSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Names a new chat after its first message.
 *
 * The request runs in the application scope, so it survives navigation and the
 * Stop button, and it is cancelled when the chat is deleted. It never touches
 * the request log, the context estimate or the message rows: the only thing it
 * stores is the title.
 */
class ChatTitleGenerator(
    private val appScope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val llama: LlamaServerManager,
    private val api: ChatApi,
) {

    /** What the model needs to name the chat. */
    data class Request(
        val chatId: Long,
        val text: String,
        val attachmentNames: List<String>,
        val provider: ProviderEntity,
        val modelId: String,
        /** Set for an on-device model, which runs after the turn instead. */
        val localModel: LocalModelEntity? = null,
        /** Identifies the turn the message belongs to. */
        val turnToken: Long = 0L,
    )

    private val running = ConcurrentHashMap<Long, Job>()
    private val waiting = ConcurrentHashMap<Long, Request>()
    private val failed = ConcurrentHashMap<Long, Request>()

    /** The token of the last turn that finished successfully, per chat. */
    private val finishedTurns = ConcurrentHashMap<Long, Long>()

    /**
     * Called right after the first user message of a new chat was stored. A
     * hosted model is asked right away, in parallel with the turn; an on-device
     * model waits until the turn has finished, because the local server has
     * one slot.
     */
    fun onFirstMessage(request: Request) {
        if (request.text.isBlank() && request.attachmentNames.isEmpty()) return
        val local = request.localModel
        if (local != null && !local.isInstruct) {
            // A base model cannot follow the instruction.
            return
        }
        appScope.launch(Dispatchers.IO) {
            val settings = runCatching { settingsRepository.readSettings() }.getOrNull() ?: return@launch
            if (!settings.aiChatTitles) return@launch
            if (!chatRepository.hasTemporaryTitle(request.chatId)) return@launch
            if (local != null) {
                waiting[request.chatId] = request
            } else {
                start(request, retryAllowed = true)
            }
        }
    }

    /**
     * Called when a turn finished successfully. An on-device title request
     * starts now, and a failed request gets its one retry.
     */
    fun onTurnFinished(chatId: Long, turnToken: Long) {
        finishedTurns[chatId] = turnToken
        val pending = waiting.remove(chatId)
        if (pending != null) {
            if (pending.turnToken != turnToken) {
                // Another turn has already started: the local server is busy.
                return
            }
            appScope.launch(Dispatchers.IO) {
                if (chatRepository.hasTemporaryTitle(chatId)) start(pending, retryAllowed = false)
            }
            return
        }
        val retry = failed.remove(chatId) ?: return
        appScope.launch(Dispatchers.IO) {
            if (chatRepository.hasTemporaryTitle(chatId)) start(retry, retryAllowed = false)
        }
    }

    /** The chat is gone: stop waiting and cancel a running request. */
    fun cancel(chatId: Long) {
        waiting.remove(chatId)
        failed.remove(chatId)
        finishedTurns.remove(chatId)
        running.remove(chatId)?.cancel()
    }

    private fun start(request: Request, retryAllowed: Boolean) {
        if (running.containsKey(request.chatId)) return
        val job = appScope.launch(Dispatchers.IO) {
            try {
                val title = requestTitle(request)
                if (title.isNullOrBlank()) {
                    onFailure(request, retryAllowed)
                    return@launch
                }
                chatRepository.applyGeneratedTitle(request.chatId, title)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onFailure(request, retryAllowed)
            }
        }
        running[request.chatId] = job
        job.invokeOnCompletion { running.remove(request.chatId) }
    }

    private fun onFailure(request: Request, retryAllowed: Boolean) {
        // Never the message text and never the key.
        Log.w(TAG, "The chat title request failed")
        if (!retryAllowed) return
        val finished = finishedTurns[request.chatId]
        if (finished != null && finished >= request.turnToken) {
            // The turn already finished, so the one retry can start now.
            appScope.launch(Dispatchers.IO) {
                if (chatRepository.hasTemporaryTitle(request.chatId)) {
                    start(request, retryAllowed = false)
                }
            }
            return
        }
        failed[request.chatId] = request
    }

    /**
     * Asks the model for a title. The request has no tools, no reasoning
     * effort, no usage reporting and no hidden instruction lines, and it
     * carries only the first message.
     */
    private suspend fun requestTitle(request: Request): String? {
        val local = request.localModel
        val endpoint = local?.let { llama.ensureRunning(it) }
        val baseUrl = endpoint?.baseUrl ?: request.provider.baseUrl
        val apiKey = endpoint?.apiKey ?: providerRepository.apiKeyOf(request.provider)
        val maxTokens = if (local != null) LOCAL_MAX_TOKENS else null
        var body = chatRepository.buildTitleRequestBody(
            modelId = request.modelId,
            systemPrompt = TITLE_SYSTEM_PROMPT,
            userText = userText(request),
            maxTokens = maxTokens,
        )
        if (local != null) llama.beginRequest()
        try {
            val content = try {
                api.completeChat(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    requestJson = body,
                    local = local != null,
                    callTimeoutSeconds = if (local != null) LOCAL_TIMEOUT_SECONDS else TIMEOUT_SECONDS,
                )
            } catch (error: ApiException) {
                // The one parameter retry: a provider that rejects max_tokens
                // gets the request again without it.
                if (maxTokens == null || !isParameterError(error)) throw error
                body = chatRepository.buildTitleRequestBody(
                    modelId = request.modelId,
                    systemPrompt = TITLE_SYSTEM_PROMPT,
                    userText = userText(request),
                    maxTokens = null,
                )
                api.completeChat(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    requestJson = body,
                    local = local != null,
                    callTimeoutSeconds = if (local != null) LOCAL_TIMEOUT_SECONDS else TIMEOUT_SECONDS,
                )
            }
            // The shared splitter removes <think> blocks; reasoning fields are
            // ignored on purpose.
            val answer = ThinkingParser.splitStored(content, null).second
            return TitleSanitizer.sanitize(answer).ifBlank { null }
        } finally {
            if (local != null) llama.endRequest()
        }
    }

    private fun isParameterError(error: ApiException): Boolean {
        val code = error.code ?: return false
        if (code != 400 && code != 422) return false
        val message = error.message.orEmpty().lowercase()
        return message.contains("max_tokens") ||
            message.contains("max tokens") ||
            message.contains("unknown parameter") ||
            message.contains("unsupported parameter") ||
            message.contains("unknown field") ||
            message.contains("unrecognized")
    }

    /** The first message, cut short, plus the names of the attached files. */
    private fun userText(request: Request): String {
        val text = request.text.trim().take(MAX_TEXT)
        val names = request.attachmentNames.filter { it.isNotBlank() }
        return if (names.isEmpty()) {
            text
        } else {
            listOf(text, "[attached: ${names.joinToString(", ")}]")
                .filter { it.isNotBlank() }
                .joinToString("\n")
        }
    }

    private companion object {
        const val TAG = "ChatTitle"

        /** The system prompt of the title request. */
        const val TITLE_SYSTEM_PROMPT =
            "Write a short title for this chat based on the user's first message. " +
                "Use 2 to 6 words, in the same language as the message. " +
                "No quotes, no emoji, no markdown, no trailing punctuation. " +
                "Reply with the title only."

        const val TIMEOUT_SECONDS = 30L
        const val LOCAL_TIMEOUT_SECONDS = 90L
        const val LOCAL_MAX_TOKENS = 200
        const val MAX_TEXT = 1_000
    }
}
