package com.knox.app.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.ChatEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.theme.KnoxTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private sealed interface SidebarRow {
    data class Header(val label: String, val first: Boolean) : SidebarRow
    data class ChatRow(val chat: ChatEntity) : SidebarRow
}

@Composable
fun SidebarContent(
    chats: List<ChatEntity>,
    activeChatId: Long?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onSearchFocusChange: (Boolean) -> Unit,
    onSelectChat: (Long) -> Unit,
    onChatLongPress: (ChatEntity) -> Unit,
    selecting: Boolean,
    selectedIds: Set<Long>,
    onStartSelecting: () -> Unit,
    onStopSelecting: () -> Unit,
    onToggleSelected: (Long) -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (selecting) {
                Row(
                    Modifier.fillMaxWidth().height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText(
                        "${selectedIds.size} selected",
                        style = KnoxTheme.typography.row,
                        modifier = Modifier.weight(1f),
                    )
                    KnoxIconButton(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete selected",
                        onClick = onDeleteSelected,
                        tint = colors.danger,
                        enabled = selectedIds.isNotEmpty(),
                        size = 40.dp,
                        iconSize = 20.dp,
                    )
                    KnoxIconButton(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Cancel selection",
                        onClick = onStopSelecting,
                        tint = colors.textPrimary,
                        size = 40.dp,
                        iconSize = 20.dp,
                    )
                }
            } else {
                SearchPill(searchQuery, onSearchChange, onSearchFocusChange)
            }
        }

        val rows = remember(chats) { buildRows(chats) }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            items(rows, key = { rowKey(it) }) { row ->
                when (row) {
                    is SidebarRow.Header -> HeaderRow(row, selecting, onStartSelecting)
                    is SidebarRow.ChatRow -> ChatRowItem(
                        chat = row.chat,
                        active = row.chat.id == activeChatId,
                        selecting = selecting,
                        selected = selectedIds.contains(row.chat.id),
                        onSelectChat = onSelectChat,
                        onChatLongPress = onChatLongPress,
                        onToggleSelected = onToggleSelected,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIconButton(
                imageVector = Icons.Outlined.Settings,
                contentDescription = "Settings",
                onClick = onOpenSettings,
                tint = colors.textSecondary,
                size = 44.dp,
                iconSize = 24.dp,
            )
        }
    }
}

@Composable
private fun SearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearchFocusChange: (Boolean) -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(Icons.Outlined.Search, null, Modifier.size(20.dp), colors.textSecondary)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                KText(
                    "Search chat content...",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onSearchFocusChange(it.hasFocus) },
                textStyle = KnoxTheme.typography.secondary.copy(color = colors.textPrimary),
                singleLine = true,
                cursorBrush = SolidColor(colors.accent),
            )
        }
    }
}

@Composable
private fun HeaderRow(
    header: SidebarRow.Header,
    selecting: Boolean,
    onStartSelecting: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            header.label,
            color = colors.textSecondary,
            style = KnoxTheme.typography.small,
            modifier = Modifier.weight(1f),
        )
        if (header.first && !selecting) {
            KnoxIconButton(
                imageVector = Icons.Outlined.List,
                contentDescription = "Select chats",
                onClick = onStartSelecting,
                tint = colors.textSecondary,
                size = 34.dp,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun ChatRowItem(
    chat: ChatEntity,
    active: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onSelectChat: (Long) -> Unit,
    onChatLongPress: (ChatEntity) -> Unit,
    onToggleSelected: (Long) -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) colors.accentChipBg else Color.Transparent)
            .pointerInput(chat.id, selecting) {
                detectTapGestures(
                    onTap = { if (selecting) onToggleSelected(chat.id) else onSelectChat(chat.id) },
                    onLongPress = { onChatLongPress(chat) },
                )
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            SelectionCircle(selected)
            Spacer(Modifier.width(10.dp))
        }
        // The generated title replaces the temporary one, so it fades in.
        Crossfade(
            targetState = chat.title,
            animationSpec = tween(150),
            modifier = Modifier.weight(1f),
            label = "chatTitle",
        ) { title ->
            KText(
                title,
                color = colors.textPrimary,
                style = KnoxTheme.typography.row,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SelectionCircle(selected: Boolean) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.accent else Color.Transparent)
            .border(1.5.dp, if (selected) colors.accent else colors.textSecondary, RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(14.dp), colors.onAccent)
        }
    }
}

private fun rowKey(row: SidebarRow): Any = when (row) {
    is SidebarRow.Header -> "h_" + row.label
    is SidebarRow.ChatRow -> "c_" + row.chat.id
}

private fun buildRows(chats: List<ChatEntity>): List<SidebarRow> {
    val rows = mutableListOf<SidebarRow>()
    var lastLabel: String? = null
    chats.forEach { chat ->
        val label = groupLabel(chat.updatedAt)
        if (label != lastLabel) {
            rows.add(SidebarRow.Header(label, first = lastLabel == null))
            lastLabel = label
        }
        rows.add(SidebarRow.ChatRow(chat))
    }
    return rows
}

private fun groupLabel(timestamp: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val now = Calendar.getInstance()
    val diff = (now.get(Calendar.YEAR) * 366 + now.get(Calendar.DAY_OF_YEAR)) -
        (then.get(Calendar.YEAR) * 366 + then.get(Calendar.DAY_OF_YEAR))
    return when {
        diff <= 0 -> "Today"
        diff == 1 -> "Yesterday"
        diff < 7 -> "7 Days"
        diff < 30 -> "30 Days"
        else -> SimpleDateFormat("MMM yyyy", Locale.US).format(then.time)
    }
}