package com.knox.app.ui.nav

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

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
