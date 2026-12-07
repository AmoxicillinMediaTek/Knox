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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** A tool-call delta from one SSE chunk. `index` may be missing. */
data class ToolCallDelta(
    val index: Int?,
    val id: String?,
    val name: String?,
    val arguments: String?,
)

sealed interface StreamEvent {
    data class Delta(
        val content: String?,
        val reasoning: String?,
        val toolCalls: List<ToolCallDelta> = emptyList(),
        val finishReason: String? = null,
    ) : StreamEvent

    data object Completed : StreamEvent

    /** The provider rejected `tools`; the request is retried without them. */
    data object ToolsUnsupported : StreamEvent
}

class ApiException(message: String, val code: Int? = null) : IOException(message)

class ChatApi(
    private val client: OkHttpClient,
    private val json: Json,
) {

    // ---------------------------------------------------------------- models

    suspend fun listModels(baseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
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
            parseModelIds(result.body.orEmpty())
        } catch (e: ApiException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw ApiException("Invalid base URL. Check the address and try again.")
        } catch (e: IOException) {
            throw ApiException("Network error: ${e.message ?: "could not reach the server"}")
        }
    }

    // --------------------------------------------------------------- stream

    fun streamChat(baseUrl: String, apiKey: String, requestJson: String): Flow<StreamEvent> = callbackFlow {
        val request = Request.Builder()
            .url(chatCompletionsUrl(baseUrl))
            .apply {
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                header("Accept", "text/event-stream")
            }
            .post(requestJson.toRequestBody(JSON_MEDIA))
            .build()

        RequestLog.start(request.url.toString(), requestJson)
        val call = client.newCall(request)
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
                    if (isActive) close(ApiException(readableError(code, detail), code))
                    return@launch
                }
                parseStream(response) { event -> trySend(event) }
                if (isActive) close()
            } catch (t: Throwable) {
                if (isActive) close(ApiException("Network error: ${t.message ?: "stream failed"}"))
            }
        }

        awaitClose {
            call.cancel()
            job.cancel()
        }
    }

    private suspend fun parseStream(response: Response, emit: (StreamEvent) -> Unit) {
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
                            emit(parsePayload(dataBuffer.toString().trim()))
                            dataBuffer.clear()
                        }
                    }
                }
            }
            if (dataBuffer.isNotEmpty()) {
                emit(parsePayload(dataBuffer.toString().trim()))
            }
        }
    }

    /**
     * Reads content, reasoning and tool_calls independently from every chunk.
     * Tool calls are never gated on content/reasoning being absent.
     */
    private fun parsePayload(payload: String): StreamEvent {
        if (payload == "[DONE]") return StreamEvent.Completed
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject ?: return StreamEvent.Completed
            val choices = root["choices"] as? JsonArray
            if (choices == null || choices.isEmpty()) return StreamEvent.Completed
            val choice = choices.firstOrNull() as? JsonObject ?: return StreamEvent.Completed
            val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject)
            val finishReason = choice["finish_reason"].stringOrNull()
            val content = delta?.get("content").textContent()
            val reasoning = delta?.get("reasoning_content").stringOrNull()
                ?: delta?.get("reasoning").stringOrNull()
            val toolCalls = parseToolCallDeltas(delta?.get("tool_calls"))
            if (content == null && reasoning == null && toolCalls.isEmpty() && finishReason == null) {
                return StreamEvent.Completed
            }
            StreamEvent.Delta(content, reasoning, toolCalls, finishReason)
        } catch (t: Throwable) {
            Log.e("ChatApi", "Could not parse SSE payload: " + (t.message ?: ""), t)
            StreamEvent.Completed
        }
    }

    private fun parseToolCallDeltas(element: JsonElement?): List<ToolCallDelta> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val function = obj["function"] as? JsonObject
            val index = (obj["index"] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }
                ?.content
                ?.toIntOrNull()
            ToolCallDelta(
                index = index,
                id = obj["id"].stringOrNull(),
                name = function?.get("name").stringOrNull(),
                arguments = function?.get("arguments").argumentsString(),
            )
        }
    }

    private fun JsonElement?.textContent(): String? {
        if (this == null || this is JsonNull) return null
        return when (this) {
            is JsonPrimitive -> content
            is JsonArray -> mapNotNull { (it as? JsonObject)?.get("text").stringOrNull() }.joinToString("")
            else -> null
        }
    }

    private fun JsonElement?.argumentsString(): String? {
        if (this == null || this is JsonNull) return null
        return when (this) {
            is JsonPrimitive -> content
            else -> toString()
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

    private fun parseModelIds(body: String): List<String> {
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
                is JsonPrimitive -> element.takeIf { it.isString }?.content
                is JsonObject -> element["id"].stringOrNull() ?: element["name"].stringOrNull()
                else -> null
            }
        }.distinct().sorted()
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
            if (!message.isNullOrBlank()) return message.take(400)
        }
        return trimmed.take(400)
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
