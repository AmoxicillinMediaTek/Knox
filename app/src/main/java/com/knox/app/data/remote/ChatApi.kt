package com.knox.app.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface StreamEvent {
    data class Delta(
        val content: String?,
        val reasoning: String?,
        val toolCalls: List<ToolCallDelta> = emptyList(),
        val finishReason: String? = null,
        val usage: Usage? = null,
    ) : StreamEvent

    data object Completed : StreamEvent

    /** The provider rejected `tools`; the request is retried without them. */
    data object ToolsUnsupported : StreamEvent
}

/** Real token usage from a provider stream chunk. */
data class Usage(
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
)

enum class FailureKind { HTTP, NETWORK, TIMEOUT, INTERRUPTED }

/**
 * HTTP or transport failure. `message` is the provider's own error message
 * when it gave one; the ViewModel turns this into an inline turn notice.
 */
class ApiException(
    message: String,
    val code: Int? = null,
    val kind: FailureKind = FailureKind.HTTP,
    val host: String? = null,
    val path: String? = null,
    val body: String? = null,
) : IOException(message)

/** A model returned by `/models`, with whatever capabilities the server discloses. */
data class RemoteModel(
    val id: String,
    val contextLength: Long? = null,
    val supportsVision: Boolean? = null,
    val supportsReasoning: Boolean? = null,
    val supportsTools: Boolean? = null,
)

class ChatApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val localClient: OkHttpClient = client,
) {

    // ---------------------------------------------------------------- models

    suspend fun listModels(baseUrl: String, apiKey: String): List<RemoteModel> = withContext(Dispatchers.IO) {
        val primary = modelsUrl(baseUrl)
        try {
            var result = get(primary, apiKey)
            if (result.code == 404) {
                val alternate = alternateModelsUrl(primary)
                if (alternate != null) result = get(alternate, apiKey)
            }
            if (result.code !in 200..299) {
                throw ApiException(readableError(result.code, result.message))
            }
            parseModels(result.body.orEmpty())
        } catch (e: ApiException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw ApiException("Invalid base URL. Check the address and try again.")
        } catch (e: IOException) {
            throw ApiException("Network error: ${e.message ?: "could not reach the server"}")
        }
    }

    // --------------------------------------------------------------- stream

    fun streamChat(
        baseUrl: String,
        apiKey: String,
        requestJson: String,
        meta: RequestLog.RequestMeta = RequestLog.RequestMeta(),
    ): Flow<StreamEvent> = callbackFlow {
        val request = Request.Builder()
            .url(chatCompletionsUrl(baseUrl))
            .apply {
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                header("Accept", "text/event-stream")
            }
            .post(requestJson.toRequestBody(JSON_MEDIA))
            .build()

        RequestLog.beginRequest(request.url.toString(), requestJson, meta)
        val url = request.url
        val call = (if (meta.local) localClient else client).newCall(request)
        val job = launch(Dispatchers.IO) {
            try {
                val response = call.execute()
                RequestLog.setStatus(response.code)
                if (!response.isSuccessful) {
                    val code = response.code
                    val statusMessage = response.message
                    val errorBody = runCatching { response.body?.string() }.getOrNull().orEmpty()
                    response.close()
                    val detail = extractErrorDetail(errorBody).ifBlank { statusMessage }
                    if (isActive) {
                        close(
                            ApiException(
                                detail,
                                code = code,
                                host = url.host,
                                path = url.encodedPath,
                                body = errorBody.take(2_000),
                            ),
                        )
                    }
                    return@launch
                }
                val terminal = parseStream(response) { event -> trySend(event) }
                if (isActive) {
                    if (!terminal.sawDone && !terminal.sawFinish) {
                        close(
                            ApiException(
                                "The stream ended before it finished.",
                                kind = FailureKind.INTERRUPTED,
                                host = url.host,
                                path = url.encodedPath,
                            ),
                        )
                    } else {
                        close()
                    }
                }
            } catch (t: Throwable) {
                if (isActive) close(t.asApiFailure(url))
            }
        }

        awaitClose {
            call.cancel()
            job.cancel()
        }
    }

    /**
     * One plain completion, without streaming. Used for short answers that are
     * not part of a chat turn, so it never touches the request log.
     */
    suspend fun completeChat(
        baseUrl: String,
        apiKey: String,
        requestJson: String,
        local: Boolean = false,
        callTimeoutSeconds: Long = 30L,
    ): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(chatCompletionsUrl(baseUrl))
            .apply {
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
            }
            .post(requestJson.toRequestBody(JSON_MEDIA))
            .build()
        val call = (if (local) localClient else client).newCall(request)
        call.timeout().timeout(callTimeoutSeconds, TimeUnit.SECONDS)
        call.execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ApiException(
                    extractErrorDetail(body).ifBlank { response.message },
                    code = response.code,
                    host = request.url.host,
                    path = request.url.encodedPath,
                    body = body.take(2_000),
                )
            }
            parseMessageContent(body)
        }
    }

    /** The text of the first choice: a plain string or an array of text parts. */
    private fun parseMessageContent(body: String): String {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return ""
        val choices = root["choices"] as? JsonArray ?: return ""
        val choice = choices.firstOrNull() as? JsonObject ?: return ""
        val message = choice["message"] as? JsonObject ?: return ""
        val content = message["content"] ?: return ""
        return when (content) {
            is JsonPrimitive -> if (content is JsonNull) "" else content.content
            is JsonArray -> buildString {
                content.forEach { part ->
                    val element = part as? JsonObject ?: return@forEach
                    val text = element["text"]
                    if (text is JsonPrimitive && text !is JsonNull) append(text.content)
                }
            }
            else -> ""
        }
    }

    private data class Terminal(val sawDone: Boolean, val sawFinish: Boolean)

    private suspend fun parseStream(response: Response, emit: (StreamEvent) -> Unit): Terminal {
        var sawDone = false
        var sawFinish = false
        response.use { resp ->
            val source = resp.body!!.source()
            val dataBuffer = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                RequestLog.recordLine(line)
                when {
                    line.startsWith("data:") -> dataBuffer.append(line.removePrefix("data:").trim()).append('\n')
                    line.isEmpty() -> {
                        if (dataBuffer.isNotEmpty()) {
                            val payload = dataBuffer.toString().trim()
                            dataBuffer.clear()
                            if (payload == "[DONE]") sawDone = true
                            val event = parsePayload(payload)
                            if (event is StreamEvent.Delta && !event.finishReason.isNullOrBlank()) sawFinish = true
                            emit(event)
                        }
                    }
                }
            }
            if (dataBuffer.isNotEmpty()) {
                val payload = dataBuffer.toString().trim()
                if (payload == "[DONE]") sawDone = true
                val event = parsePayload(payload)
                if (event is StreamEvent.Delta && !event.finishReason.isNullOrBlank()) sawFinish = true
                emit(event)
            }
        }
        return Terminal(sawDone, sawFinish)
    }

    private fun Throwable.asApiFailure(url: HttpUrl): ApiException {
        if (this is ApiException) return this
        val kind = when (this) {
            is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> FailureKind.TIMEOUT
            is java.net.UnknownHostException, is java.net.ConnectException -> FailureKind.NETWORK
            else -> FailureKind.NETWORK
        }
        return ApiException(
            message ?: javaClass.simpleName,
            kind = kind,
            host = url.host,
            path = url.encodedPath,
        )
    }

    /**
     * Reads content, reasoning and tool_calls independently from every chunk.
     * Tool calls are never gated on content/reasoning being absent.
     */
    private fun parsePayload(payload: String): StreamEvent {
        if (payload == "[DONE]") return StreamEvent.Completed
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject ?: return StreamEvent.Completed
            val usage = parseUsage(root)
            val choices = root["choices"] as? JsonArray
            if (choices == null || choices.isEmpty()) {
                return if (usage != null) {
                    StreamEvent.Delta(null, null, emptyList(), null, usage)
                } else {
                    StreamEvent.Completed
                }
            }

            var content: String? = null
            var reasoning: String? = null
            var finishReason: String? = null
            val toolCalls = mutableListOf<ToolCallDelta>()
            var signal = false

            for (choiceElement in choices) {
                val choice = choiceElement as? JsonObject ?: continue
                val delta = choice["delta"] as? JsonObject
                val message = choice["message"] as? JsonObject

                val piece = delta?.get("content").textContent() ?: message?.get("content").textContent()
                if (!piece.isNullOrEmpty()) {
                    content = (content ?: "") + piece
                    signal = true
                }
                val thought = delta?.get("reasoning_content").stringOrNull()
                    ?: delta?.get("reasoning").stringOrNull()
                    ?: message?.get("reasoning_content").stringOrNull()
                    ?: message?.get("reasoning").stringOrNull()
                if (!thought.isNullOrEmpty()) {
                    reasoning = (reasoning ?: "") + thought
                    signal = true
                }
                val reason = choice["finish_reason"].stringOrNull()
                if (!reason.isNullOrBlank()) {
                    finishReason = reason
                    RequestLog.noteFinishReason(reason)
                    signal = true
                }
                collectToolCalls(delta, message, toolCalls).let { if (it) signal = true }
            }

            if (!signal && toolCalls.isEmpty() && usage == null) return StreamEvent.Completed
            StreamEvent.Delta(content, reasoning, toolCalls, finishReason, usage)
        } catch (t: Throwable) {
            Log.e("ChatApi", "Could not parse SSE payload: " + (t.message ?: ""), t)
            StreamEvent.Completed
        }
    }

    private fun parseUsage(root: JsonObject): Usage? {
        val usage = root["usage"] as? JsonObject ?: return null
        val prompt = usage["prompt_tokens"].intOrNull()
        val completion = usage["completion_tokens"].intOrNull()
        val total = usage["total_tokens"].intOrNull()
        if (prompt == null && completion == null && total == null) return null
        return Usage(prompt, completion, total)
    }

    /** Returns true when at least one tool call entry was found. */
    private fun collectToolCalls(
        delta: JsonObject?,
        message: JsonObject?,
        into: MutableList<ToolCallDelta>,
    ): Boolean {
        val deltaCalls = parseToolCallEntries(delta?.get("tool_calls"), fromMessage = false)
        if (deltaCalls.isNotEmpty()) {
            into.addAll(deltaCalls)
            return true
        }
        val legacyDelta = delta?.get("function_call")
        if (legacyDelta is JsonObject) {
            into.add(legacyFunctionCall(legacyDelta))
            return true
        }
        val messageCalls = parseToolCallEntries(message?.get("tool_calls"), fromMessage = true)
        if (messageCalls.isNotEmpty()) {
            into.addAll(messageCalls)
            return true
        }
        val legacyMessage = message?.get("function_call")
        if (legacyMessage is JsonObject) {
            into.add(legacyFunctionCall(legacyMessage))
            return true
        }
        return false
    }

    private fun parseToolCallEntries(element: JsonElement?, fromMessage: Boolean): List<ToolCallDelta> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val function = obj["function"] as? JsonObject
            val indexElement = obj["index"]
            val index = when (indexElement) {
                is JsonPrimitive -> if (indexElement is JsonNull) null else indexElement.content.toIntOrNull()
                else -> null
            }
            val id = (obj["id"] ?: function?.get("id")).stringOrNull()?.takeIf { it.isNotBlank() }
            val name = (function?.get("name") ?: obj["name"]).stringOrNull()?.takeIf { it.isNotBlank() }
            val argumentsElement = firstPresent(
                function?.get("arguments"),
                obj["arguments"],
                obj["input"],
                obj["parameters"],
                function?.get("input"),
                function?.get("parameters"),
            )
            val (argumentsText, completeValue) = ToolCallAccumulator.argumentsFrom(argumentsElement)
            ToolCallDelta(
                index = index,
                id = id,
                name = name,
                arguments = argumentsText,
                argumentsComplete = completeValue || fromMessage,
            )
        }
    }

    private fun legacyFunctionCall(function: JsonObject): ToolCallDelta {
        val (argumentsText, completeValue) = ToolCallAccumulator.argumentsFrom(function["arguments"])
        return ToolCallDelta(
            index = 0,
            id = null,
            name = function["name"].stringOrNull()?.takeIf { it.isNotBlank() },
            arguments = argumentsText,
            argumentsComplete = completeValue,
        )
    }

    private fun firstPresent(vararg elements: JsonElement?): JsonElement? =
        elements.firstOrNull { it != null && it !is JsonNull }

    private fun JsonElement?.textContent(): String? {
        if (this == null || this is JsonNull) return null
        return when (this) {
            is JsonPrimitive -> content
            is JsonArray -> mapNotNull { (it as? JsonObject)?.get("text").stringOrNull() }.joinToString("")
            else -> null
        }
    }

    // --------------------------------------------------------------- helpers

    private data class HttpResult(val code: Int, val message: String, val body: String?)

    private fun get(url: String, apiKey: String): HttpResult {
        val request = Request.Builder()
            .url(url)
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            return HttpResult(response.code, response.message, if (response.isSuccessful) text else null)
        }
    }

    private fun parseModels(body: String): List<RemoteModel> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val array: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                val data = root["data"]
                when (data) {
                    is JsonArray -> data
                    is JsonObject -> (data["data"] as? JsonArray) ?: JsonArray(emptyList())
                    else -> JsonArray(emptyList())
                }
            }

            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { element ->
            when (element) {
                is JsonPrimitive -> element.takeIf { it.isString }?.content?.let { RemoteModel(it) }
                is JsonObject -> {
                    val id = element["id"].stringOrNull() ?: element["name"].stringOrNull()
                    if (id.isNullOrBlank()) null else element.toRemoteModel(id)
                }

                else -> null
            }
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    private fun JsonObject.toRemoteModel(id: String): RemoteModel {
        val architecture = this["architecture"] as? JsonObject
        val topProvider = this["top_provider"] as? JsonObject

        val contextLength = sequenceOf(
            this["context_length"],
            this["context_window"],
            this["max_context_length"],
            this["max_model_len"],
            topProvider?.get("context_length"),
            this["inputTokenLimit"],
        ).firstNotNullOfOrNull { it.longOrNull() }

        val modalityList = (architecture?.get("input_modalities")
            ?: this["input_modalities"]
            ?: this["modalities"]) as? JsonArray
        val modalities = modalityList?.mapNotNull { it.stringOrNull() }
        val architectureModality = architecture?.get("modality").stringOrNull()
        val visionFromModality = architectureModality
            ?.substringBefore("->")
            ?.split(',', '+', '/', '|')
            ?.any { it.trim().equals("image", ignoreCase = true) } == true
        val supportsVision = this["supports_vision"].booleanOrNull()
            ?: when {
                modalities != null -> modalities.any { it.equals("image", ignoreCase = true) }
                architectureModality != null -> visionFromModality
                else -> null
            }

        val supportedParameters = (this["supported_parameters"] as? JsonArray)
            ?.mapNotNull { it.stringOrNull()?.lowercase() }
        val supportFlags = this["supported_parameters"] as? JsonObject

        val reasoningFromParams = supportedParameters?.any {
            it == "reasoning" || it == "include_reasoning" || it == "reasoning_effort"
        } ?: supportFlags?.get("reasoning").booleanOrNull()
        val supportsReasoning = this["supports_reasoning"].booleanOrNull()
            ?: this["supports_reasoning_effort"].booleanOrNull()
            ?: reasoningFromParams

        val toolsFromParams = supportedParameters?.any { it == "tools" || it == "tool_choice" }
            ?: supportFlags?.get("tools").booleanOrNull()
        val supportsTools = this["supports_tools"].booleanOrNull()
            ?: this["supports_function_calling"].booleanOrNull()
            ?: toolsFromParams

        return RemoteModel(
            id = id,
            contextLength = contextLength,
            supportsVision = supportsVision,
            supportsReasoning = supportsReasoning,
            supportsTools = supportsTools,
        )
    }

    private fun JsonElement?.longOrNull(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.toLongOrNull() ?: primitive.content.toDoubleOrNull()?.toLong()
    }

    private fun JsonElement?.intOrNull(): Int? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.toIntOrNull() ?: primitive.content.toDoubleOrNull()?.toInt()
    }

    private fun JsonElement?.booleanOrNull(): Boolean? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return when (primitive.content.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun modelsUrl(raw: String): String {
        val base = raw.trim().trimEnd('/')
        return when {
            base.endsWith("/models") -> base
            base.endsWith("/model") -> base
            else -> "$base/models"
        }
    }

    private fun alternateModelsUrl(url: String): String? = when {
        url.endsWith("/models") -> url.dropLast("/models".length) + "/model"
        else -> null
    }

    private fun chatCompletionsUrl(raw: String): String {
        val base = raw.trim().trimEnd('/')
        return when {
            base.endsWith("/chat/completions") -> base
            base.endsWith("/models") -> base.dropLast("/models".length) + "/chat/completions"
            base.endsWith("/model") -> base.dropLast("/model".length) + "/chat/completions"
            else -> "$base/chat/completions"
        }
    }

    private fun readableError(code: Int, message: String): String = when (code) {
        401 -> "Invalid API key (401 Unauthorized). Check the key and try again."
        403 -> "Access forbidden (403). Your key may not allow this."
        404 -> "Endpoint not found (404). Check the base URL."
        429 -> "Rate limited (429). Try again in a moment."
        in 500..599 -> "Server error ($code). The provider is having trouble."
        else -> "HTTP $code: $message"
    }

    private fun extractErrorDetail(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""
        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
        if (root is JsonObject) {
            val error = root["error"]
            val message = when (error) {
                is JsonObject -> error["message"].stringOrNull()
                is JsonPrimitive -> error.takeIf { it !is JsonNull }?.content
                else -> null
            } ?: root["message"].stringOrNull()
            if (!message.isNullOrBlank()) return message.take(2_000)
        }
        return trimmed.take(2_000)
    }

    private fun JsonElement?.stringOrNull(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
