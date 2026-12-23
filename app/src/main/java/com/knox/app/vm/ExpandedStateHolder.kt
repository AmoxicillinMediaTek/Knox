package com.knox.app.vm

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateMapOf

/** The open/closed state of one drop-down. */
@Immutable
data class Expansion(
    val expanded: Boolean,
    /** True once the user opened or closed it; the automatic collapse stops then. */
    val userToggled: Boolean = false,
    /**
     * True once the user scrolled this drop-down's own content. It also stops
     * the automatic collapse, but unlike [userToggled] it does not switch the
     * streaming thinking tail to the finished markdown viewer.
     */
    val scrolled: Boolean = false,
)

/**
 * The expanded state of every drop-down in the chat (thinking accordion, tool
 * rows, compaction row).
 *
 * It lives in the ViewModel, not in Room and not in the message list, so the
 * state is never part of a stored message, the list keys and content types
 * never depend on it, and it survives a rotation. Every drop-down is keyed by
 * a stable id: the message id, the tool call id or the compaction id.
 */
class ExpandedStateHolder {

    private val states = mutableStateMapOf<String, Expansion>()

    /** The current state, or the default when the user never touched it. */
    fun expansion(key: String, defaultExpanded: Boolean): Expansion =
        states[key] ?: Expansion(defaultExpanded)

    /** A manual toggle: the state flips and the automatic collapse stops. */
    fun toggle(key: String, defaultExpanded: Boolean): Expansion {
        val current = expansion(key, defaultExpanded)
        val next = current.copy(expanded = !current.expanded, userToggled = true)
        states[key] = next
        return next
    }

    /** Marks the drop-down content as manually scrolled without toggling it. */
    fun markScrolled(key: String, defaultExpanded: Boolean) {
        val current = states[key] ?: Expansion(defaultExpanded)
        if (current.scrolled) return
        states[key] = current.copy(scrolled = true)
    }

    /** The automatic open/close (a tool that starts, thinking that ends). */
    fun setExpanded(key: String, expanded: Boolean) {
        val current = expansion(key, expanded)
        if (current.expanded == expanded) return
        states[key] = current.copy(expanded = expanded)
    }

    fun clear() {
        states.clear()
    }

    companion object {
        fun thinkingKey(messageId: Long): String = "think:$messageId"

        fun toolKey(callId: String): String = "tool:$callId"

        fun compactionKey(messageId: Long): String = "compact:$messageId"
    }
}
