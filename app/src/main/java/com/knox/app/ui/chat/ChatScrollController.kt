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
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow

/** Key of the final 1 dp item that every chat scroll targets. */
internal const val CHAT_BOTTOM_ANCHOR_KEY = "bottom-anchor"

/**
 * The only object allowed to scroll the chat list.
 *
 * [follow] is on at start, send, the scroll-to-bottom button and whenever the
 * user reaches the bottom. It turns off when a user drag begins away from the
 * bottom (checked once per drag), never because of a scroll the app made.
 *
 * All content-growth triggers and explicit requests are conflated into a single
 * collector that scrolls at most once per frame and only while following, idle
 * and able to scroll forward. No other code calls a lazy-list scroll function.
 */
@Stable
internal class ChatScrollController(
    val listState: LazyListState,
    private val spacingPx: Float,
    private val anchorHeightPx: Float,
    private val dragThresholdPx: Float,
) {
    var follow by mutableStateOf(true)
        private set

    var dragging by mutableStateOf(false)
        private set

    /** One pending scroll request; the follow loop consumes it in its coroutine. */
    private val requests = Channel<Unit>(Channel.CONFLATED)

    fun onStart() {
        follow = true
        requests.trySend(Unit)
        Log.d(TAG, "follow on: start")
    }

    fun onSend() {
        follow = true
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
        requests.trySend(Unit)
        Log.d(TAG, "follow on: request")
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
     * Single scroll owner. Content growth emits (item count, last real item
     * size); explicit requests are injected through a conflated channel. Both
     * are conflated, waited to the next frame, then at most one
     * `scrollToItem(anchor)` runs.
     */
    suspend fun runFollowLoop() {
        val contentTriggers = snapshotFlow {
            val info = listState.layoutInfo
            val lastReal = info.visibleItemsInfo.lastOrNull { it.key != CHAT_BOTTOM_ANCHOR_KEY }
            info.totalItemsCount to (lastReal?.size ?: 0)
        }.distinctUntilChanged().map { Unit }

        merge(contentTriggers, requests.receiveAsFlow())
            .conflate()
            .collect {
                if (!canScrollNow()) return@collect
                withFrameNanos { }
                if (!canScrollNow()) return@collect
                val anchorIndex = listState.layoutInfo.totalItemsCount - 1
                if (anchorIndex >= 0) listState.scrollToItem(anchorIndex)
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