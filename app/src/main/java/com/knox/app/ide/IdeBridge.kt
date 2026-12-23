package com.knox.app.ide

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A request from the IDE to return to the chat screen. */
data class ChatReturnRequest(
    val chatId: Long? = null,
    val newProjectId: Long? = null,
    /** Only used when the composer is empty; never overwrites typed text. */
    val prefill: String? = null,
)

/**
 * Small app-level mailbox used by the IDE sparkle button to activate a chat
 * and, when appropriate, prefill the composer on return. The chat screen
 * consumes it; nothing is persisted.
 */
class IdeBridge {
    private val _pending = MutableStateFlow<ChatReturnRequest?>(null)
    val pending: StateFlow<ChatReturnRequest?> = _pending.asStateFlow()

    fun requestChat(chatId: Long, prefill: String?) {
        _pending.value = ChatReturnRequest(chatId = chatId, prefill = prefill)
    }

    fun requestNewChat(projectId: Long) {
        _pending.value = ChatReturnRequest(newProjectId = projectId)
    }

    /**
     * Takes the pending request and clears it in one go, so it can never be
     * delivered (and applied) twice.
     */
    fun consume(): ChatReturnRequest? {
        val request = _pending.value
        _pending.value = null
        return request
    }
}