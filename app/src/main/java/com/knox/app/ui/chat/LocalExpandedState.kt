package com.knox.app.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf
import com.knox.app.vm.ExpandedStateHolder

/**
 * The drop-down state of the chat. It is owned by the ViewModel, so it lives
 * through a rotation and is never part of a stored message.
 */
val LocalExpandedState = staticCompositionLocalOf<ExpandedStateHolder?> { null }
