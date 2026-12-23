package com.knox.app.ui.chat

import android.util.Log
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Key of the final 1 dp item that every chat scroll targets. */
internal const val CHAT_BOTTOM_ANCHOR_KEY = "bottom-anchor"

/**
 * The only object allowed to scroll the chat list.
 *
 * [follow] is turned on by send, start, the scroll-to-bottom button and the
 * near-bottom detector while the list is being scrolled by the user. Follow is
 * turned off only by a drag gesture that starts on the chat list and leaves
 * the near-bottom zone, or by a nested hand-over from the thinking viewer
 * while a turn is active.
 *
 * The near-bottom detector is the only reader of `layoutInfo` in this class:
 * it turns follow on (never off), updates the scroll-to-bottom button and
 * publishes a content-layout tick for the scroll trigger. The detector never
 * scrolls. The scroll trigger reads only primitives and is only followed while
 * a turn is active ([turnActive]); a finished chat never scrolls by itself.
 */
@Stable
internal class ChatScrollController(
    val listState: LazyListState,
    private val nearBottomHiddenPx: Float = 48f,
    /** True while a turn is running: connecting, streaming, a tool or a compaction. */
    private val turnActive: () -> Boolean = { false },
) {
    var follow by mutableStateOf(true)
        private set

    /** True while the user drags the list itself (updated by the drag observer). */
    var dragging by mutableStateOf(false)
        private set

    /** Last index of the list (the bottom anchor), kept by the list itself. */
    internal var bottomIndex by mutableIntStateOf(-1)

    /** Visibility of the scroll-to-bottom button, computed by the detector. */
    var showScrollToBottom by mutableStateOf(false)
        private set

    /** Latest layout content tick, published by the near-bottom detector. */
    private var contentTick by mutableIntStateOf(0)

    /** Latest near-bottom result, read by the drag observer (never layoutInfo). */
    @Volatile private var nearBottom = true

    /** Set on a nested hand-over so the next scroll delta counts as scrolling. */
    @Volatile private var nestedScrolling = false

    /** One pending scroll request consumed by the single scroll loop. */
    private val requests = Channel<Unit>(Channel.CONFLATED)

    /** An explicit request stays pending until the list can really scroll. */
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

    /** The scroll-to-bottom button, compaction and keyboard end here. */
    fun goToBottom() {
        follow = true
        explicitPending = true
        requests.trySend(Unit)
        Log.d(TAG, "follow on: request")
    }

    /**
     * A drop-down was toggled by the user while a turn is running. It never
     * scrolls the list and turns follow off so the layout change cannot yank
     * the chat; the scroll-to-bottom button brings follow back.
     */
    fun onManualToggle() {
        if (turnActive() && follow) {
            Log.d(TAG, "follow off: manual toggle")
            follow = false
        }
    }

    /**
     * Nested hand-over from the thinking viewer: a downward user drag while a
     * turn is active stops following. The next list delta is treated as a
     * user-initiated scroll so the detector may turn follow back on near the
     * bottom. Never scrolls the list itself.
     */
    fun onNestedHandOver() {
        if (!turnActive()) return
        if (follow) Log.d(TAG, "follow off: nested hand-over")
        follow = false
        nestedScrolling = true
    }

    /** One coroutine tree owns the detector, the drag observer and the scroll loop. */
    suspend fun run() = coroutineScope {
        launch { observeDragAndHandOver() }
        launch { nearBottomDetector() }
        launch { runFollowLoop() }
    }

    /**
     * Drag observer. It never reads `layoutInfo`: it only watches the list's
     * `interactionSource`, scroll primitives and the [nearBottom] boolean the
     * detector publishes. A drag from the list turns follow off once its
     * position is not near the bottom; it never turns follow on.
     */
    private suspend fun observeDragAndHandOver() = coroutineScope {
        launch {
            listState.interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> {
                        dragging = true
                        if (!nearBottom) {
                            if (follow) Log.d(TAG, "follow off: list drag start")
                            follow = false
                        }
                    }

                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragging = false
                    }
                }
            }
        }
        launch {
            // While the finger drags the list, follow stays off whenever the
            // gesture moves outside the near-bottom zone. Reads primitives
            // only; nearBottom is updated by the detector. Waiting one frame
            // lets the detector publish the near-bottom value for this delta.
            snapshotFlow {
                Triple(
                    dragging,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                )
            }.distinctUntilChanged().collect { (isDragging, _, _) ->
                if (!isDragging) return@collect
                withFrameNanos { }
                if (dragging && !nearBottom && follow) {
                    Log.d(TAG, "follow off: drag away from bottom")
                    follow = false
                }
            }
        }
    }

    /**
     * The only reader of `layoutInfo` in this class. On every layout/scroll
     * emission it computes near-bottom and the scroll-to-bottom button metrics,
     * publishes the content tick, and turns follow ON only while the list is
     * being scrolled by a list drag, a fling, or a nested hand-over and the
     * position is near the bottom. It never turns follow off and never scrolls.
     */
    private suspend fun nearBottomDetector() {
        var lastPosition: Pair<Int, Int>? = null
        snapshotFlow {
            val state = listState
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val last = visible.lastOrNull()
            val atEnd = !state.canScrollForward
            val near = when {
                atEnd -> true
                info.totalItemsCount == 0 -> true
                last == null -> false
                last.key == CHAT_BOTTOM_ANCHOR_KEY -> true
                last.index == info.totalItemsCount - 2 -> {
                    val viewportEnd = info.viewportEndOffset - info.afterContentPadding
                    val hidden = (last.offset + last.size - viewportEnd).coerceAtLeast(0)
                    hidden <= nearBottomHiddenPx
                }
                else -> false
            }
            val itemCount = (info.totalItemsCount - 1).coerceAtLeast(0)
            val average = if (visible.isEmpty()) {
                0f
            } else {
                visible.sumOf { it.size } / visible.size.toFloat()
            }
            val contentEnd = info.viewportEndOffset - info.afterContentPadding
            val hidden = last?.let {
                (it.offset + it.size - contentEnd).coerceAtLeast(0)
            } ?: 0
            val after = last?.let { info.totalItemsCount - it.index - 1 } ?: 0
            val distance = hidden + after * average
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            DetectorSnapshot(
                nearBottom = near,
                position = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset,
                scrolling = dragging || state.isScrollInProgress || nestedScrolling,
                layoutKey = info.totalItemsCount * 31 + (last?.let { it.size + it.offset } ?: 0),
                button = ScrollButtonMetrics(
                    distance = distance.toFloat(),
                    viewport = viewport.toFloat(),
                    itemCount = itemCount,
                    atBottom = atEnd,
                ),
            )
        }.distinctUntilChanged().collect { snapshot ->
            nearBottom = snapshot.nearBottom
            nestedScrolling = false
            // Every layout/scroll change counts as content growth for the
            // scroll trigger, including text growing inside an existing item.
            contentTick++
            val scrolled = snapshot.position != lastPosition
            lastPosition = snapshot.position
            if (scrolled && snapshot.scrolling && snapshot.nearBottom) {
                if (!follow) Log.d(TAG, "follow on: near bottom while scrolling")
                follow = true
            }
            val shown = showScrollToBottom
            val metrics = snapshot.button
            val next = when {
                shown && (
                    metrics.atBottom ||
                        metrics.itemCount < 6 ||
                        metrics.distance < metrics.viewport * 0.5f
                    ) -> false

                !shown && !metrics.atBottom &&
                    metrics.itemCount >= 6 &&
                    metrics.distance >= metrics.viewport -> true

                else -> shown
            }
            if (next != shown) showScrollToBottom = next
        }
    }

    /**
     * Single scroll owner. Explicit requests (send, scroll-to-bottom button,
     * chat opened) arrive through a conflated channel and always scroll.
     * Content growth triggers only read primitives (indices, offset, and the
     * detector's [contentTick]) and are only followed while a turn is active.
     * Both wait for the next frame and then run at most one
     * `scrollToItem(anchor)`.
     */
    suspend fun runFollowLoop() {
        val contentTriggers = snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                contentTick,
            )
        }.distinctUntilChanged()

        coroutineScope {
            launch {
                requests.receiveAsFlow().collect { scrollToAnchor(explicit = true) }
            }
            launch {
                contentTriggers.collect {
                    if (explicitPending) {
                        scrollToAnchor(explicit = true)
                    } else if (turnActive() && follow) {
                        scrollToAnchor(explicit = false)
                    }
                }
            }
        }
    }

    /** One scroll to the bottom anchor, at most one per frame. */
    private suspend fun scrollToAnchor(explicit: Boolean) {
        if (!canScrollNow()) {
            if (explicit) explicitPending = true
            return
        }
        withFrameNanos { }
        if (!canScrollNow()) {
            if (explicit) explicitPending = true
            return
        }
        val index = bottomIndex
        if (index >= 0) {
            listState.scrollToItem(index)
            explicitPending = false
        }
    }

    /** Follow, idle, and not already clamped at the end. */
    private fun canScrollNow(): Boolean =
        follow && !dragging && !listState.isScrollInProgress && listState.canScrollForward

    /** The metrics of the scroll-to-bottom button. */
    private data class ScrollButtonMetrics(
        val distance: Float,
        val viewport: Float,
        val itemCount: Int,
        val atBottom: Boolean,
    )

    private data class DetectorSnapshot(
        val nearBottom: Boolean,
        val position: Pair<Int, Int>,
        val scrolling: Boolean,
        val layoutKey: Int,
        val button: ScrollButtonMetrics,
    )

    private companion object {
        const val TAG = "ChatScroll"
    }
}
