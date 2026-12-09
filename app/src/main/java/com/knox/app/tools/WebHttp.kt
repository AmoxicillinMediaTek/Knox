package com.knox.app.tools

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Small shared HTTP layer for the web tools: the browser identity and a call
 * wrapper that cancels the OkHttp call when the coroutine is cancelled, so the
 * Stop button aborts an in-flight request.
 */
internal object WebHttp {

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    const val ACCEPT_LANGUAGE = "en-US,en;q=0.8"

    suspend fun execute(call: Call): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                resumeResponse(continuation, response)
            }
        })
    }

    private fun resumeResponse(continuation: CancellableContinuation<Response>, response: Response) {
        if (continuation.isCancelled) {
            response.close()
        } else {
            continuation.resume(response)
        }
    }

    /** Builds a GET request with the shared browser headers and no cookies. */
    fun getRequest(url: String, accept: String?): Request {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", ACCEPT_LANGUAGE)
        if (accept != null) builder.header("Accept", accept)
        return builder.build()
    }
}
