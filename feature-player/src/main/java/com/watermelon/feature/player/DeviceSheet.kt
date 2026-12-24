package com.watermelon.feature.player

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.data.devices.LinkedDevice
import com.watermelon.data.devices.RemoteControl
import kotlinx.coroutines.delay

private val LinkedDevice.icon: ImageVector get() = if (isPc) Icons.Default.Computer else Icons.Default.Smartphone

/** Where the other device's song is, moving along while it plays. */
@Composable
private fun positionOf(device: LinkedDevice): Long {
    val position by produceState(device.position(), device) { while (true) { value = device.position(); delay(500) } }
    return position
}

/** Says when a move didn't work, wherever the user is in the app. */
@Composable
fun DeviceMessages(viewModel: PlayerViewModel) {
    val context = LocalContext.current
    val message by viewModel.remote.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); viewModel.remote.clearMessage() }
    }
}

/** The mini-player while the music plays on another device: its buttons work there. */
@Composable
internal fun RemoteMiniPlayer(modifier: Modifier, device: LinkedDevice, remote: RemoteControl, onDevices: () -> Unit) {
    val s = device.state
    fun act(what: RemoteControl.() -> Unit) { remote.control(device.id); remote.what() }
    MiniPlayerContent(
        modifier = modifier,
        state = PlayerUiState(
            currentTitle = s?.song?.title ?: "Nothing playing", currentArtist = s?.song?.artist.orEmpty(), artworkUrl = s?.song?.cover.orEmpty(),
            currentSongId = s?.song?.id.orEmpty(), isPlaying = s?.playing == true, isRadioStream = s != null && s.type != "song",
            positionMs = positionOf(device), durationMs = s?.song?.ms ?: 0, hasNext = s?.next == true, hasPrevious = s?.previous == true
        ),
        onClick = onDevices,
        onPrevious = { act { previous() } },
        onTogglePlayPause = { act { toggle() } },
        onNext = { act { next() } },
        onDevices = onDevices,
        playingOn = device.name
    )
}

/** The user's devices that are open now. Choosing one moves the music there, at the same second. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceSheet(viewModel: PlayerViewModel, onDismiss: () -> Unit) {
    val remote = viewModel.remote
    val devices by remote.devices.collectAsStateWithLifecycle()
    val online by remote.online.collectAsStateWithLifecycle()
    val target by remote.target.collectAsStateWithLifecycle()
    val moving by remote.moving.collectAsStateWithLifecycle()
    val here by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { remote.check() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Play on", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            DeviceRow(
                Icons.Default.Smartphone, "This phone", here.currentTitle.takeIf { target == null && it.isNotBlank() },
                chosen = target == null, busy = moving == RemoteControl.HERE
            ) { remote.moveTo(RemoteControl.HERE) }
            devices.forEach { d ->
                DeviceRow(d.icon, d.name, d.state?.let { (if (it.playing) "Playing: " else "Paused: ") + it.song.title }, target?.id == d.id, moving == d.id) { remote.moveTo(d.id) }
            }
            if (devices.isEmpty()) Text(
                if (online) "No other device is open. Open Watermelon on your computer or another phone with the same account and it appears here."
                else "Connecting… Your devices appear here when this phone is online.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)
            )
            target?.let { RemoteSliders(it, remote) }
        }
    }
}

/** Position and volume of the device that plays. */
@Composable
private fun RemoteSliders(device: LinkedDevice, remote: RemoteControl) {
    val s = device.state ?: return
    val colors = SliderDefaults.colors(thumbColor = WatermelonRed, activeTrackColor = WatermelonRed, inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(horizontal = 8.dp).padding(top = 8.dp)) {
        if (s.type == "song" && s.song.ms > 0) {
            val position = positionOf(device)
            var dragged by remember(s.song.id) { mutableStateOf<Float?>(null) }
            Slider(
                dragged ?: (position.toFloat() / s.song.ms).coerceIn(0f, 1f), { dragged = it }, colors = colors,
                onValueChangeFinished = { dragged?.let { remote.seek((it * s.song.ms).toLong()) }; dragged = null }
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(clock(dragged?.let { (it * s.song.ms).toLong() } ?: position), style = MaterialTheme.typography.labelSmall, color = quiet)
                Text(clock(s.song.ms), style = MaterialTheme.typography.labelSmall, color = quiet)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, "Volume on ${device.name}", tint = quiet, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            // Sent when the finger lets go, not a hundred times on the way.
            var dragged by remember(s.volume) { mutableStateOf<Float?>(null) }
            Slider(dragged ?: s.volume, { dragged = it }, Modifier.weight(1f), colors = colors, onValueChangeFinished = { dragged?.let(remote::volume) })
        }
    }
}

private fun clock(ms: Long) = (ms / 1000).let { "%d:%02d".format(it / 60, it % 60) }

@Composable
private fun DeviceRow(icon: ImageVector, name: String, detail: String?, chosen: Boolean, busy: Boolean, onClick: () -> Unit) {
    val color = if (chosen) WatermelonRed else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (chosen) WatermelonRed.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(enabled = !busy, onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = WatermelonRed, strokeWidth = 2.dp)
        else if (chosen) Icon(Icons.Default.Check, "Chosen", tint = WatermelonRed, modifier = Modifier.size(22.dp))
    }
}
