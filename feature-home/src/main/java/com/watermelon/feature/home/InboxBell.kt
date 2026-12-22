package com.watermelon.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.domain.model.Broadcast
import com.watermelon.domain.model.FriendRequest
import kotlinx.coroutines.delay

/** Bell in the Home top bar. Shown only when something is waiting: an update, a request or a message. */
@Composable
fun InboxBell(snackbarHostState: SnackbarHostState, viewModel: InboxViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let { snackbarHostState.showSnackbar(it); viewModel.clearMessage() }
    }

    AnimatedVisibility(visible = state.count > 0, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        IconButton(onClick = { viewModel.refresh(); open = true }) {
            BadgedBox(badge = {
                Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                    Text(if (state.count > 9) "9+" else state.count.toString())
                }
            }) {
                Icon(Icons.Default.Notifications, contentDescription = "Notifications: ${state.count}")
            }
        }
    }

    if (open) {
        InboxPopup(
            state = state,
            onUpdate = { open = false; viewModel.openUpdate() },
            onRespond = viewModel::respond,
            onDismissMessage = viewModel::dismiss,
            onDismissNotice = viewModel::dismissNotice,
            onClearAll = viewModel::clearAll,
            onClose = { open = false }
        )
    }
}

/** Notifications panel that drops down from the top of the screen. */
@Composable
private fun InboxPopup(
    state: InboxState,
    onUpdate: () -> Unit,
    onRespond: (FriendRequest, Boolean) -> Unit,
    onDismissMessage: (Broadcast) -> Unit,
    onDismissNotice: (com.watermelon.domain.model.Notice) -> Unit,
    onClearAll: () -> Unit,
    onClose: () -> Unit
) {
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    var closing by remember { mutableStateOf(false) }
    fun close() { closing = true; visible.targetState = false }
    LaunchedEffect(closing, visible.isIdle) { if (closing && visible.isIdle) onClose() }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ::close),
            contentAlignment = Alignment.TopCenter
        ) {
            AnimatedVisibility(
                visibleState = visible,
                enter = fadeIn(tween(180)) + slideInVertically(tween(260)) { -it / 6 } + scaleIn(tween(260), initialScale = 0.96f),
                exit = fadeOut(tween(150)) + slideOutVertically(tween(180)) { -it / 8 }
            ) {
                Surface(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        // Swallow taps so they don't close the panel.
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 16.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                ) {
                    Column {
                        // Header
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Notifications", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                                Text(
                                    if (state.count == 0) "You're all caught up" else "${state.count} new",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (state.count > 0) {
                                TextButton(onClick = onClearAll) {
                                    Icon(Icons.Default.DoneAll, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Clear all", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            IconButton(onClick = ::close) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))

                        if (state.count == 0) {
                            EmptyInbox()
                            LaunchedEffect(Unit) { delay(1200); close() }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                                contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                state.update?.let { update ->
                                    item(key = "h_update") { SectionLabel("App update") }
                                    item(key = "update") {
                                        InboxCard(
                                            icon = Icons.Default.SystemUpdate,
                                            title = "Watermelon ${update.version} is ready",
                                            body = update.notes.lineSequence().map { it.trim().removePrefix("- ").removePrefix("* ") }
                                                .firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: "Tap Update to install the new version."
                                        ) {
                                            Button(
                                                onClick = onUpdate,
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                                            ) { Text("Update") }
                                        }
                                    }
                                }
                                if (state.requests.isNotEmpty()) {
                                    item(key = "h_req") { SectionLabel("Requests") }
                                    items(state.requests, key = { "req_${it.id}" }) { request ->
                                        RequestCard(request, busy = request.id in state.busyIds, onRespond = onRespond)
                                    }
                                }
                                if (state.notices.isNotEmpty()) {
                                    item(key = "h_notice") { SectionLabel("Friends") }
                                    items(state.notices, key = { "n_${it.id}" }) { n ->
                                        InboxCard(
                                            icon = if (n.kind == com.watermelon.domain.model.Notice.Kind.BLEND_DELETED) Icons.Default.Shuffle else Icons.Default.Groups,
                                            title = n.text,
                                            body = when (n.kind) {
                                                com.watermelon.domain.model.Notice.Kind.BLEND_DELETED -> "It's been removed from your Library. Start a new one any time."
                                                com.watermelon.domain.model.Notice.Kind.COLLAB_LEFT -> "They can't add or remove songs any more."
                                                com.watermelon.domain.model.Notice.Kind.COLLAB_DELETED -> "The playlist is gone for everyone."
                                            }
                                        ) {
                                            IconButton(onClick = { onDismissNotice(n) }) {
                                                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                if (state.messages.isNotEmpty()) {
                                    item(key = "h_msg") { SectionLabel("Messages") }
                                    items(state.messages, key = { "msg_${it.id}" }) { msg ->
                                        InboxCard(icon = Icons.Default.Campaign, title = "From Watermelon", body = msg.message, maxBodyLines = 6) {
                                            IconButton(onClick = { onDismissMessage(msg) }) {
                                                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp)
    )
}

@Composable
private fun EmptyInbox() {
    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.NotificationsNone, null, tint = MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.height(10.dp))
        Text("All caught up", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
        Text("Nothing new right now", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RequestCard(request: FriendRequest, busy: Boolean, onRespond: (FriendRequest, Boolean) -> Unit) {
    val blend = request.kind == FriendRequest.Kind.BLEND
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.BottomEnd) {
                Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text(request.otherName.trimStart('@').take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                    if (!request.otherAvatar.isNullOrBlank()) {
                        AsyncImage(model = request.otherAvatar, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(46.dp).clip(CircleShape))
                    }
                }
                Box(
                    Modifier.size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(2.dp)
                        .clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) { Icon(if (blend) Icons.Default.Shuffle else Icons.Default.Groups, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp)) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (blend) "${request.otherName} wants to Blend" else "${request.otherName} invited you to collaborate",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (blend) "One playlist from both your tastes" else "On \"${request.playlistName ?: "a playlist"}\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { onRespond(request, false) },
                enabled = !busy,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            ) { Text("Decline", color = MaterialTheme.colorScheme.onSurface) }
            Button(
                onClick = { onRespond(request, true) },
                enabled = !busy,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("Accept")
            }
        }
    }
}

@Composable
private fun InboxCard(icon: ImageVector, title: String, body: String, maxBodyLines: Int = 3, action: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxBodyLines, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        action()
    }
}
