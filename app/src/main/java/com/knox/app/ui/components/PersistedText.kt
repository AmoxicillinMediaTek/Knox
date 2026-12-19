package com.knox.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

/**
 * State of a persisted text field. While [loaded] is false the field must not
 * be editable and must not show a placeholder; [text] is only the stored
 * value (or the user's edit), never a default.
 */
class PersistedTextHandle(
    val text: String,
    val loaded: Boolean,
    val onTextChange: (String) -> Unit,
    val onFocusChange: (Boolean) -> Unit,
)

/**
 * One shared pattern for editing a stored value.
 *
 * The rules are the same for text and for controls:
 *  1. [load] is a suspend read of the stored value (the first real DataStore
 *     emission). Until it returns, the UI shows no value at all.
 *  2. The value is initialized once from that read. Later [external] changes
 *     are copied only while the field is not focused and the user has not
 *     edited it, so the cursor never jumps while typing.
 *  3. Nothing is written until the user changes the value, and the initial
 *     value is never written back.
 *  4. Writes are debounced by [debounceMs] and skipped when the value already
 *     equals the last saved one. A pending write is flushed through
 *     [appScope] with NonCancellable when the composition leaves or the app
 *     goes to the background.
 */
private class PersistedStore<T : Any>(
    private val save: suspend (T) -> Unit,
) {
    /** Serializes the writes so the newest value always lands last. */
    private val mutex = Mutex()

    /** The value that still has to be written, or null when there is none. */
    private val pendingRef = AtomicReference<T?>(null)

    /** The value that is known to be stored. */
    private val savedRef = AtomicReference<T?>(null)

    /** The last value known to be in the store. */
    val saved: T? get() = savedRef.get()

    /** True once the user changed the value in this composition. */
    var edited = false

    /** Marks [value] as the value that has to reach the store. */
    fun markEdited(value: T) {
        edited = true
        pendingRef.set(value)
    }

    /** Records a value that came from the store itself. */
    fun markStored(value: T) {
        savedRef.set(value)
        pendingRef.set(null)
    }

    /** Clears the pending value only if it is still [value]. */
    fun clearPendingIf(value: T) {
        pendingRef.compareAndSet(value, null)
    }

    /**
     * Writes the pending value, if any. Safe to call from several places: the
     * mutex keeps the writes in order and the value that lands is always the
     * newest pending one, so an older value can never overwrite a newer one.
     */
    suspend fun flush() {
        mutex.withLock {
            val target = pendingRef.get() ?: return
            if (target == saved) {
                pendingRef.compareAndSet(target, null)
                return
            }
            save(target)
            savedRef.set(target)
            pendingRef.compareAndSet(target, null)
        }
    }
}

@Composable
fun rememberPersistedText(
    load: suspend () -> String,
    external: Flow<String>,
    save: suspend (String) -> Unit,
    appScope: CoroutineScope,
    debounceMs: Long = 500L,
): PersistedTextHandle {
    val loadState = rememberUpdatedState(load)
    val saveState = rememberUpdatedState(save)
    val appScopeState = rememberUpdatedState(appScope)

    val store = remember { PersistedStore<String>({ saveState.value(it) }) }
    var text by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }

    fun writePending() {
        appScopeState.value.launch(NonCancellable) {
            try {
                store.flush()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // A failed write stays pending and is retried by the next edit.
            }
        }
    }

    // 1. Read the stored value once. Until it arrives there is no value to
    //    show and nothing to edit.
    LaunchedEffect(Unit) {
        val stored = try {
            loadState.value()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            ""
        }
        store.markStored(stored)
        text = stored
        loaded = true
    }

    // 2. External changes are only adopted after the real value is loaded,
    //    and only while the field is unfocused and untouched by the user.
    LaunchedEffect(loaded, external) {
        if (!loaded) return@LaunchedEffect
        external.collect { incoming ->
            if (!store.edited && !focused && incoming != text) {
                store.markStored(incoming)
                text = incoming
            }
        }
    }

    // 3. Debounced write. The value is only written after the user changed
    //    it, and never when it equals the stored one. The write itself runs on
    //    the application scope, so a new keystroke cannot cancel it halfway.
    LaunchedEffect(text, loaded) {
        if (!loaded) return@LaunchedEffect
        if (text == store.saved) {
            store.clearPendingIf(text)
            return@LaunchedEffect
        }
        if (debounceMs > 0L) delay(debounceMs)
        writePending()
    }

    // 4. Leaving the composition or going to the background must not lose the
    //    last edit: the pending write is flushed through the app scope.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { writePending() }
    DisposableEffect(Unit) {
        onDispose { writePending() }
    }

    return PersistedTextHandle(
        text = text,
        loaded = loaded,
        onTextChange = { next ->
            if (loaded && next != text) {
                store.markEdited(next)
                text = next
            }
        },
        onFocusChange = { focused = it },
    )
}

/**
 * Shared persisted text field. Disabled with no placeholder until the stored
 * value has been read; the placeholder appears only once the field is loaded
 * and the stored text is really empty.
 */
@Composable
fun PersistedTextField(
    load: suspend () -> String,
    external: Flow<String>,
    save: suspend (String) -> Unit,
    appScope: CoroutineScope,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minHeight: Dp = 120.dp,
    debounceMs: Long = 500L,
) {
    val handle = rememberPersistedText(load, external, save, appScope, debounceMs)
    KnoxInputField(
        value = handle.text,
        onValueChange = handle.onTextChange,
        modifier = modifier,
        placeholder = if (handle.loaded) placeholder else "",
        singleLine = singleLine,
        minHeight = minHeight,
        enabled = handle.loaded,
        onFocusChange = handle.onFocusChange,
    )
}

/**
 * State of a persisted non-text setting (slider value, switch choice). [value]
 * is null until the stored value has been read; callers must not show a
 * default in the meantime.
 */
class PersistedValueHandle<T : Any>(
    val value: T?,
    val loaded: Boolean,
    val onValueChange: (T) -> Unit,
)

@Composable
fun <T : Any> rememberPersistedValue(
    load: suspend () -> T,
    external: Flow<T>,
    save: suspend (T) -> Unit,
    appScope: CoroutineScope,
    fallback: T,
    debounceMs: Long = 250L,
): PersistedValueHandle<T> {
    val loadState = rememberUpdatedState(load)
    val saveState = rememberUpdatedState(save)
    val appScopeState = rememberUpdatedState(appScope)

    val store = remember { PersistedStore<T>({ saveState.value(it) }) }
    var value by remember { mutableStateOf<T?>(null) }
    var loaded by remember { mutableStateOf(false) }

    fun writePending() {
        appScopeState.value.launch(NonCancellable) {
            try {
                store.flush()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // A failed write stays pending and is retried by the next edit.
            }
        }
    }

    LaunchedEffect(Unit) {
        val stored = try {
            loadState.value()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            fallback
        }
        store.markStored(stored)
        value = stored
        loaded = true
    }

    LaunchedEffect(loaded, external) {
        if (!loaded) return@LaunchedEffect
        external.collect { incoming ->
            if (!store.edited && incoming != value) {
                store.markStored(incoming)
                value = incoming
            }
        }
    }

    LaunchedEffect(value, loaded) {
        if (!loaded) return@LaunchedEffect
        val snapshot = value ?: return@LaunchedEffect
        if (snapshot == store.saved) {
            store.clearPendingIf(snapshot)
            return@LaunchedEffect
        }
        if (debounceMs > 0L) delay(debounceMs)
        writePending()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { writePending() }
    DisposableEffect(Unit) {
        onDispose { writePending() }
    }

    return PersistedValueHandle(
        value = value,
        loaded = loaded,
        onValueChange = { next ->
            if (loaded) {
                store.markEdited(next)
                value = next
            }
        },
    )
}
