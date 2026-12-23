package com.knox.app.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * The one follow-the-end controller shared by every streaming scroll block
 * (tool bash output, the streaming thinking viewer and the IDE run output).
 *
 * A single programmatic scroll coroutine reacts to `maxValue` changes and
 * scrolls to the end only while [follow] is on, no user gesture is active and
 * [active] is true. A user gesture is tracked from DragInteraction.Start until
 * both the drag and its fling finish. While a gesture is active every scroll
 * delta recomputes follow as `maxValue - value <= thresholdPx`, and follow is
 * re-evaluated once more when the gesture ends. The controller's own scroll
 * never sets [userGesture].
 */
@Stable
class FollowEndController(
    val scrollState: ScrollState,
    active: Boolean,
    private val thresholdPx: Float = 24f,
    private val onUserGesture: (() -> Unit)? = null,
) {
    var active: Boolean by mutableStateOf(active)

    /** True while new content at the end is followed automatically. */
    var follow: Boolean by mutableStateOf(true)
        private set

    /** True from the start of a user drag until its fling ends. */
    var userGesture: Boolean by mutableStateOf(false)
        private set

    private var dragging = false
    private var requestTick by mutableIntStateOf(0)

    private fun nearEnd(): Boolean {
        val max = scrollState.maxValue
        return max <= 0 || (max - scrollState.value) <= thresholdPx
    }

    private fun evaluate() {
        if (scrollState.maxValue <= 0) return
        follow = nearEnd()
    }

    private fun finishGesture() {
        evaluate()
        userGesture = false
    }

    /** Turns follow on and asks the one scroll coroutine to jump to the end. */
    fun jumpToEnd() {
        follow = true
        requestTick++
    }

    suspend fun run() = coroutineScope {
        launch {
            scrollState.interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> {
                        dragging = true
                        userGesture = true
                        onUserGesture?.invoke()
                    }

                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragging = false
                        if (!scrollState.isScrollInProgress) finishGesture()
                    }
                }
            }
        }
        launch {
            snapshotFlow { scrollState.isScrollInProgress }.collect { inProgress ->
                if (!inProgress && !dragging && userGesture) finishGesture()
            }
        }
        launch {
            snapshotFlow { scrollState.value to scrollState.maxValue }.collect {
                if (userGesture) evaluate()
            }
        }
        launch {
            // One coroutine owns every programmatic scroll. Conflating the
            // trigger means at most one jump per frame and one instant
            // scrollTo(maxValue), never an animation per flush.
            snapshotFlow {
                FollowTrigger(
                    maxValue = scrollState.maxValue,
                    active = active,
                    follow = follow,
                    userGesture = userGesture,
                    requestTick = requestTick,
                )
            }.conflate().collect {
                if (!follow || userGesture || !active) return@collect
                if (scrollState.maxValue <= 0) return@collect
                withFrameNanos { }
                if (follow && !userGesture && active && scrollState.maxValue > 0) {
                    scrollState.scrollTo(scrollState.maxValue)
                }
            }
        }
    }

    private data class FollowTrigger(
        val maxValue: Int,
        val active: Boolean,
        val follow: Boolean,
        val userGesture: Boolean,
        val requestTick: Int,
    )
}
