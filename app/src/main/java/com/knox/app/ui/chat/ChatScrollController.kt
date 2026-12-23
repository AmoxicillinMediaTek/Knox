package com.knox.app.ui.chat

import android.util.Log
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow

/** Key of the final 1 dp item that every chat scroll targets. */
internal const val CHAT_BOTTOM_ANCHOR_KEY = "bottom-anchor"

/**
 * The only object allowed to scroll the chat list.
 *
 * [follow] is on at start, send, the scroll-to-bottom button and whenever the
 * user reaches the bottom. It turns off when a user drag begins away from the
 * bottom (checked once per drag) and when the user opens a drop-down while a
 * turn is running. It never turns on because of a scroll the app made.
 *
 * The list only follows the content while a turn is active ([turnActive]):
 * a finished chat never scrolls by itself, so opening or closing a drop-down
 * cannot move it. Explicit requests (send, scroll-to-bottom button, chat
 * opened, keyboard) scroll even when no turn is running.
 */
@Stable
internal class ChatScrollController(
    val listState: LazyListState,
    private val spacingPx: Float,
    private val anchorHeightPx: Float,
    private val dragThresholdPx: Float,
    /** True while a turn is running: connecting, streaming, a tool or a compaction. */
    private val turnActive: () -> Boolean = { false },
) {
    var follow by mutableStateOf(true)
        private set

    var dragging by mutableStateOf(false)
        private set

    /** One pending scroll request; the follow loop consumes it in its coroutine. */
    private val requests = Channel<Unit>(Channel.CONFLATED)

    /**
     * An explicit request stays pending until it could really scroll: the
     * list is often not laid out yet when a chat is opened.
     */
    private var explicitPending = false

    fun onStart() {
        follow = true
        explicitPending = true
        requests.trySend(Unit)
        Log.d(TAG, "follow on: start")
    }

    fun onSend() {
        follow = true
        explicitPending = true
        requests.trySend(Unit)
        Log.d(TAG, "follow on: send")
    }

    fun onReachedBottom() {
        if (!follow) Log.d(TAG, "follow on: reached bottom")
        follow = true
    }

    /** The scroll-to-bottom button, compaction and keyboard end here. */
    fun goToBottom() {
        follow = true
        explicitPending = true
        requests.trySend(Unit)
        Log.d(TAG, "follow on: request")
    }

    /**
     * A drop-down was opened or closed by the user. It never scrolls and never
     * turns follow on. While a turn is running the user is reading, so follow
     * is turned off and the scroll-to-bottom button brings it back.
     */
    fun onManualToggle() {
        if (turnActive()) {
            if (follow) Log.d(TAG, "follow off: manual drop-down toggle")
            follow = false
        }
    }

    suspend fun observeDragInteractions() {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    dragging = true
                    if (distanceFromBottomPx() > dragThresholdPx) {
                        follow = false
                        Log.d(TAG, "follow off: drag start away from bottom")
                    }
                }

                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    dragging = false
                    // One final check so a drag that starts at the bottom and
                    // moves up also releases follow; this is still a single
                    // position check per gesture, not a position observer.
                    if (distanceFromBottomPx() > dragThresholdPx) {
                        follow = false
                    }
                }
            }
        }
    }

    suspend fun observeReachedBottom() {
        snapshotFlow { !listState.canScrollForward }
            .distinctUntilChanged()
            .collect { atBottom ->
                if (atBottom) onReachedBottom()
            }
    }

    /**
     * Single scroll owner. Explicit requests (send, scroll-to-bottom button,
     * chat opened) arrive through a conflated channel and always scroll.
     * Content growth emits (item count, last real item size) and is only
     * followed while a turn is active. Both wait for the next frame and then
     * run at most one `scrollToItem(anchor)`.
     */
    suspend fun runFollowLoop() {
        val contentTriggers = snapshotFlow {
            val info = listState.layoutInfo
            val lastReal = info.visibleItemsInfo.lastOrNull { it.key != CHAT_BOTTOM_ANCHOR_KEY }
            info.totalItemsCount to (lastReal?.size ?: 0)
        }.distinctUntilChanged()

        coroutineScope {
            // An explicit request (send, scroll-to-bottom button, chat opened)
            // always scrolls, also when no turn is running.
            launch {
                requests.receiveAsFlow().collect { scrollToAnchor(explicit = true) }
            }
            // Content growth is only followed while a turn is active, so a
            // finished chat never scrolls by itself. A pending explicit
            // request still runs, also without a turn.
            launch {
                contentTriggers.collect {
                    if (explicitPending) {
                        scrollToAnchor(explicit = true)
                    } else if (turnActive()) {
                        scrollToAnchor(explicit = false)
                    }
                }
            }
        }
    }

    /** One scroll to the bottom anchor, at most one per frame. */
    private suspend fun scrollToAnchor(explicit: Boolean) {
        if (!canScrollNow()) {
            // Keep an explicit request until the list can really scroll.
            if (explicit) explicitPending = true
            return
        }
        withFrameNanos { }
        if (!canScrollNow()) {
            if (explicit) explicitPending = true
            return
        }
        val anchorIndex = listState.layoutInfo.totalItemsCount - 1
        if (anchorIndex >= 0) {
            listState.scrollToItem(anchorIndex)
            explicitPending = false
        }
    }

    /** Follow, idle, and not already clamped at the end. */
    private fun canScrollNow(): Boolean =
        follow && !dragging && !listState.isScrollInProgress && listState.canScrollForward

    /** Distance from the bottom edge of the last real item to the viewport bottom. */
    fun distanceFromBottomPx(): Float {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return 0f
        val lastReal = info.visibleItemsInfo.lastOrNull { it.key != CHAT_BOTTOM_ANCHOR_KEY }
            ?: return Float.MAX_VALUE
        val anchor = info.visibleItemsInfo.lastOrNull { it.key == CHAT_BOTTOM_ANCHOR_KEY }
        val contentEnd = lastReal.offset + lastReal.size + spacingPx +
            (anchor?.size?.toFloat() ?: anchorHeightPx)
        val viewportEnd = info.viewportEndOffset - info.afterContentPadding
        return (viewportEnd - contentEnd).coerceAtLeast(0f)
    }

    private companion object {
        const val TAG = "ChatScroll"
    }
}
