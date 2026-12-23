package com.knox.app.ui.nav

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Sidebar drawer state owned above the NavHost. Keeping it out of ChatScreen
 * means the open/closed progress survives navigation to Settings and back, and
 * there is exactly one owner for the menu button, the swipe gesture and the
 * system Back handler.
 */
@Stable
class KnoxDrawerState {

    private val anim = Animatable(0f)

    /** 0 = closed, 1 = fully open. Always finite and inside 0..1. */
    val progress: Float
        get() {
            val value = anim.value
            return if (!value.isFinite()) 0f else value.coerceIn(0f, 1f)
        }

    /** Target of the current gesture/animation (0 when closed). */
    val target: Float get() = anim.targetValue

    /** Width in pixels. 0 until the root layout has measured the window. */
    var widthPx by mutableFloatStateOf(0f)
        private set

    fun updateWidth(px: Float) {
        val safe = if (!px.isFinite() || px <= 0f) 0f else px
        if (safe != widthPx) {
            widthPx = safe
            if (safe <= 0f) Log.w(TAG, "Drawer width is 0; keeping the drawer hidden")
        }
    }

    fun open(scope: CoroutineScope) {
        if (widthPx <= 0f) {
            Log.w(TAG, "Cannot open drawer: width is 0")
            return
        }
        scope.launch { anim.animateTo(1f, tween(250)) }
    }

    fun close(scope: CoroutineScope) {
        scope.launch { anim.animateTo(0f, tween(200)) }
    }

    /** Closes immediately. Called on every route change so no swipe is left behind. */
    suspend fun snapClosed() {
        if (anim.value != 0f || anim.targetValue != 0f) anim.snapTo(0f)
    }

    suspend fun stop() {
        anim.stop()
    }

    suspend fun settle() {
        anim.animateTo(if (anim.value > 0.4f) 1f else 0f, tween(220))
    }

    suspend fun dragBy(deltaPx: Float) {
        val width = widthPx
        if (width <= 0f) return
        val raw = anim.value + deltaPx / width
        if (!raw.isFinite()) {
            Log.w(TAG, "Drawer offset was not finite; ignoring drag")
            return
        }
        val next = raw.coerceIn(0f, 1f)
        if (raw != next) Log.w(TAG, "Drawer offset $raw was out of range; clamped to $next")
        anim.snapTo(next)
    }

    private companion object {
        const val TAG = "KnoxDrawer"
    }
}

/**
 * Horizontal drags (after touch slop) and taps on the scrim: a tap closes,
 * a left drag pulls the open drawer closed and a right drag is clamped.
 */
fun Modifier.drawerScrimGestures(
    drawerState: KnoxDrawerState,
    scope: CoroutineScope,
): Modifier = this
    .pointerInput(drawerState) {
        detectTapGestures { drawerState.close(scope) }
    }
    .pointerInput(drawerState) {
        detectHorizontalDragGestures(
            onDragStart = { scope.launch { drawerState.stop() } },
            onDragEnd = { scope.launch { drawerState.settle() } },
            onDragCancel = { scope.launch { drawerState.settle() } },
            onHorizontalDrag = { change, amount ->
                change.consume()
                scope.launch { drawerState.dragBy(amount) }
            },
        )
    }

/**
 * Edge swipe used on the closed drawer's 20dp left zone.
 *
 * The gesture is attached to the screen root, never to an overlay on top of
 * the content: an overlay would swallow every touch in that zone and the
 * editor below would lose its taps, its long-press selection and its marker
 * taps. This modifier therefore only *observes* the touch until a horizontal
 * drag passes the touch slop:
 *
 * - the DOWN event is never consumed, so long-press and taps keep working;
 * - a vertical drag is never consumed, so lists keep scrolling;
 * - only after the horizontal slop the movement is consumed and the drawer
 *   follows the finger.
 *
 * The gesture is ignored while the drawer is open (the scrim owns it then).
 */
fun Modifier.drawerEdgeSwipe(
    drawerState: KnoxDrawerState,
    scope: CoroutineScope,
    edgeWidth: Dp = 20.dp,
): Modifier = this.pointerInput(drawerState, edgeWidth) {
    val edgePx = with(density) { edgeWidth.toPx() }
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.x > edgePx) return@awaitEachGesture
        if (drawerState.progress > 0.99f) return@awaitEachGesture
        var lastX = down.position.x
        var dragging = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            val x = change.position.x
            val totalDx = x - down.position.x
            val totalDy = change.position.y - down.position.y
            if (!dragging) {
                if (abs(totalDx) > slop && abs(totalDx) > abs(totalDy)) {
                    dragging = true
                    lastX = x
                    scope.launch { drawerState.stop() }
                } else if (abs(totalDy) > slop) {
                    // A vertical drag belongs to the content below.
                    break
                } else {
                    continue
                }
            }
            change.consume()
            val delta = x - lastX
            lastX = x
            scope.launch { drawerState.dragBy(delta) }
        }
        if (dragging) scope.launch { drawerState.settle() }
    }
}
