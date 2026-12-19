package com.knox.app.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Lets the diff rows offer "Open in IDE" without threading another callback
 * through every message composable. Provided by ChatScreen; null outside it.
 */
val LocalOpenInIde = staticCompositionLocalOf<((Long, String, Int?) -> Unit)?> { null }