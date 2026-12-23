package com.knox.app.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Called when the user opens or closes a drop-down inside a chat turn (the
 * thinking accordion, a tool row, a diff row, the compaction row).
 *
 * The chat list uses it to stop following the content while the user reads;
 * it never scrolls and never turns the follow mode on. The automatic collapse
 * at the end of a turn is not a manual toggle and does not call this.
 */
val LocalChatManualToggle = staticCompositionLocalOf<(() -> Unit)?> { null }
