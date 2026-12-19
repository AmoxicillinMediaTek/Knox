package com.knox.app.ide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSheetBody
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp

@Composable
internal fun GitSettingsSheet(
    state: IdeScreenState,
    onDismiss: () -> Unit,
    onSaveIdentity: (String, String) -> Unit,
    onAddRemote: (String, String) -> Unit,
    onRemoveRemote: (String) -> Unit,
    onSaveCredential: (String, String, String) -> Unit,
    onRemoveCredential: (String) -> Unit,
    onRemoteDialog: (String, String) -> Unit,
) {
    val colors = KnoxTheme.colors
    var page by rememberSaveable { mutableIntStateOf(0) }
    var identityName by rememberSaveable { mutableStateOf(state.gitIdentityName) }
    var identityEmail by rememberSaveable { mutableStateOf(state.gitIdentityEmail) }
    var host by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("x-access-token") }
    var token by rememberSaveable { mutableStateOf("") }
    var reveal by rememberSaveable { mutableStateOf(false) }
    var deleteRemote by remember { mutableStateOf<String?>(null) }
    KnoxBottomSheet(onDismiss = onDismiss) {
        BackHandler(enabled = page != 0) { page = 0 }
        when (page) {
            0 -> KnoxSheetBody {
                KText("Git settings", style = KnoxTheme.typography.title)
                Spacer(Modifier.height(8.dp))
                SheetRow(
                    "Identity",
                    subtitle = if (state.gitIdentityName.isBlank()) "Required before the first commit"
                    else "${state.gitIdentityName} <${state.gitIdentityEmail}>",
                    onClick = { page = 1 },
                )
                SheetRow(
                    "Remotes",
                    subtitle = if (state.gitRemotes.isEmpty()) "No remotes" else "${state.gitRemotes.size} remote(s)",
                    onClick = { page = 2 },
                )
                SheetRow(
                    "Credentials",
                    subtitle = if (state.gitCredentialHosts.isEmpty()) "No saved tokens"
                    else state.gitCredentialHosts.joinToString(", "),
                    onClick = { page = 3 },
                )
            }

            1 -> KnoxSheetBody {
                GitSettingsHeader("Identity", onBack = { page = 0 })
                KnoxInputField(
                    value = identityName,
                    onValueChange = { identityName = it },
                    placeholder = "Name",
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                KnoxInputField(
                    value = identityEmail,
                    onValueChange = { identityEmail = it },
                    placeholder = "Email",
                    singleLine = true,
                )
                Spacer(Modifier.height(12.dp))
                KnoxButton(
                    "Save identity",
                    onClick = { onSaveIdentity(identityName.trim(), identityEmail.trim()) },
                    enabled = identityName.isNotBlank() && identityEmail.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            2 -> KnoxSheetBody {
                GitSettingsHeader("Remotes", onBack = { page = 0 })
                if (state.gitRemotes.isEmpty()) {
                    KText(
                        "No remotes configured.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small,
                    )
                }
                state.gitRemotes.forEach { remote ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onRemoteDialog(remote.name, remote.url) }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            KText(
                                remote.name,
                                color = colors.textPrimary,
                                style = TextStyle(fontSize = scaledSp(14f), fontWeight = FontWeight.Bold),
                            )
                            KText(
                                remote.url,
                                color = colors.textSecondary,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = scaledSp(12f),
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { onRemoteDialog(remote.name, remote.url) },
                            contentAlignment = Alignment.Center,
                        ) {
                            KText("Edit", color = colors.accent, style = TextStyle(fontSize = scaledSp(12f)))
                        }
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { deleteRemote = remote.name },
                            contentAlignment = Alignment.Center,
                        ) {
                            KnoxIcon(Icons.Outlined.Delete, "Delete remote", Modifier.size(16.dp), colors.danger)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                KnoxButton(
                    "Add remote",
                    onClick = { onRemoteDialog("", "") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                KText(
                    "Only https:// URLs are supported. SSH isn't supported; use an access token.",
                    color = colors.textSecondary,
                    style = TextStyle(fontSize = scaledSp(11f)),
                )
            }

            3 -> KnoxSheetBody {
                GitSettingsHeader("Credentials", onBack = { page = 0 })
                KText(
                    "Tokens are encrypted with the Android Keystore and never written to the remote URL.",
                    color = colors.textSecondary,
                    style = TextStyle(fontSize = scaledSp(12f)),
                )
                Spacer(Modifier.height(10.dp))
                if (state.gitCredentialHosts.isNotEmpty()) {
                    state.gitCredentialHosts.forEach { savedHost ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surface)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                KText(
                                    savedHost,
                                    color = colors.textPrimary,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = scaledSp(12f),
                                    ),
                                )
                                KText(
                                    "Saved",
                                    color = Color(0xFF34D399),
                                    style = TextStyle(fontSize = scaledSp(11f)),
                                )
                            }
                            KText(
                                "Remove",
                                color = colors.danger,
                                style = TextStyle(fontSize = scaledSp(12f)),
                                modifier = Modifier.clickable { onRemoveCredential(savedHost) }.padding(6.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                KText("Add credential", style = TextStyle(fontSize = scaledSp(13f), fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(6.dp))
                KnoxInputField(
                    value = host,
                    onValueChange = { host = it },
                    placeholder = "Host (e.g. github.com)",
                    singleLine = true,
                )
                Spacer(Modifier.height(6.dp))
                KnoxInputField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "Username",
                    singleLine = true,
                )
                Spacer(Modifier.height(6.dp))
                KnoxInputField(
                    value = token,
                    onValueChange = { token = it },
                    placeholder = "Access token",
                    singleLine = true,
                    masked = !reveal,
                    trailing = {
                        KText(
                            if (reveal) "Hide" else "Show",
                            color = colors.accent,
                            style = TextStyle(fontSize = scaledSp(12f)),
                            modifier = Modifier.clickable { reveal = !reveal }.padding(6.dp),
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                KnoxButton(
                    "Save token",
                    onClick = {
                        if (host.isNotBlank() && token.isNotBlank()) {
                            onSaveCredential(
                                host.trim(),
                                username.trim().ifBlank { "x-access-token" },
                                token,
                            )
                            token = ""
                            reveal = false
                        }
                    },
                    enabled = host.isNotBlank() && token.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    if (deleteRemote != null) {
        KnoxConfirmDialog(
            title = "Delete remote?",
            message = "This removes the remote from this repository.",
            confirmText = "Delete",
            onConfirm = {
                deleteRemote?.let(onRemoveRemote)
                deleteRemote = null
            },
            onDismiss = { deleteRemote = null },
        )
    }
}

@Composable
private fun GitSettingsHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.KeyboardArrowLeft, "Back", Modifier.size(20.dp), KnoxTheme.colors.textPrimary)
        }
        Spacer(Modifier.width(6.dp))
        KText(title, style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
}