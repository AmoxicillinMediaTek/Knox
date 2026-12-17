package com.knox.app.ui.chat

import android.util.Log
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Key of the final 1 dp item that every chat scroll targets. */
internal const val CHAT_BOTTOM_ANCHOR_KEY = "bottom-anchor"

/**
 * The only object allowed to scroll the chat list.
 *
 * [follow] is on at start, send, the scroll-to-bottom button, and whenever the
 * user reaches the bottom. It turns off only for a user drag that moves more
 * than 24 dp away from the bottom. The follow loop scrolls to the trailing
 * anchor item, never to the last message, so a tall streaming message keeps its
 * bottom edge in view.
 */
@Stable
internal class ChatScrollController(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val spacingPx: Float,
    private val anchorHeightPx: Float,
    private val dragThresholdPx: Float,
) {
    var follow by mutableStateOf(true)
        private set

    var dragging by mutableStateOf(false)
        private set

    fun onStart() {
        follow = true
        Log.d(TAG, "follow on: start")
    }

    fun onSend() {
        follow = true
        Log.d(TAG, "follow on: send")
    }

    fun onReachedBottom() {
        if (!follow) Log.d(TAG, "follow on: reached bottom")
        follow = true
    }

    /** The scroll-to-bottom button and the compact action both come through here. */
    fun goToBottom() {
        follow = true
        Log.d(TAG, "follow on: button")
        scope.launch { scrollToAnchor() }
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
     * Scrolls whenever the item count or the height of the last real item
     * changes (a streaming message grows in place). It does nothing while the
     * user is dragging or a fling is running, so the two never fight.
     */
    suspend fun runFollowLoop() {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastReal = info.visibleItemsInfo.lastOrNull { it.key != CHAT_BOTTOM_ANCHOR_KEY }
            info.totalItemsCount to (lastReal?.size ?: 0)
        }.distinctUntilChanged().collect {
            if (follow && !dragging && !listState.isScrollInProgress) {
                scrollToAnchor()
            }
        }
    }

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

    private suspend fun scrollToAnchor() {
        val anchorIndex = listState.layoutInfo.totalItemsCount - 1
        if (anchorIndex < 0) return
        listState.scrollToItem(anchorIndex)
    }

    private companion object {
        const val TAG = "ChatScroll"
    }
}
