package com.watermelon.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.theme.WatermelonRed
import kotlinx.coroutines.delay

@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    viewModel: PlayerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val devices by viewModel.remote.devices.collectAsStateWithLifecycle()
    val elsewhere by viewModel.shownDevice.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    if (picking) DeviceSheet(viewModel) { picking = false }

    elsewhere?.let { device ->
        RemoteMiniPlayer(modifier, device, viewModel.remote) { picking = true }
        return
    }

    // Only render when there is a real loaded track. Title/artist alone can stick
    // around from a previously played song after stop/sign-out and would otherwise
    // leave a blank card hovering above the bottom nav.
    val hasTrack = state.currentSongId.isNotBlank() ||
        (state.isRadioStream && state.currentTitle.isNotBlank())
    if (!hasTrack) return

    MiniPlayerContent(
        modifier = modifier,
        state = state,
        onClick = onClick,
        onPrevious = viewModel::playPrevious,
        onTogglePlayPause = viewModel::togglePlayPause,
        onNext = viewModel::playNext,
        onToggleFavorite = viewModel::toggleFavorite,
        onDevices = { picking = true },
        hasDevices = devices.isNotEmpty()
    )
}

@Composable
fun MiniPlayerContent(
    modifier: Modifier = Modifier,
    state: PlayerUiState,
    onClick: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onDevices: () -> Unit = {},
    /** Another device is open now: the devices button lights up. */
    hasDevices: Boolean = false,
    /** The music plays on this other device. */
    playingOn: String? = null
) {
    val maxWidth = adaptiveMaxContentWidth()
    val widthModifier = if (maxWidth == androidx.compose.ui.unit.Dp.Unspecified)
        Modifier.fillMaxWidth()
    else
        Modifier.fillMaxWidth().widthIn(max = maxWidth)
    Card(
        modifier = modifier
            .then(widthModifier)
            .height(58.dp)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                onClick = onClick,
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ),
        shape = RoundedCornerShape(20.dp),
        // Nearly solid so text behind it can't mix with the song title. No elevation:
        // a shadow under a see-through card shows up as a dark rectangle.
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
        ),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            LinearProgressIndicator(
                progress = {
                    if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs.toFloat() else 0f
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.TopCenter),
                color = WatermelonRed,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp)
                    .align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = state.artworkUrl.takeIf { it.isNotBlank() }
                        ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                    contentDescription = null,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = state.currentTitle,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = playingOn?.let { "Playing on $it" } ?: state.currentArtist,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (playingOn != null) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (playingOn == null && (state.isRadioStream || state.currentSongId.isNotBlank())) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (state.isFavorite) "Remove from favorites" else "Add to favorites",
                            modifier = Modifier.size(20.dp),
                            tint = if (state.isFavorite) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }
                IconButton(onClick = onDevices, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Devices,
                        contentDescription = "Play on another device",
                        modifier = Modifier.size(20.dp),
                        tint = if (hasDevices || playingOn != null) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
                IconButton(
                    onClick = onPrevious,
                    enabled = state.hasPrevious,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        modifier = Modifier.size(20.dp),
                        tint = if (state.hasPrevious) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(22.dp),
                        tint = WatermelonRed
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = state.hasNext,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = "Next",
                        modifier = Modifier.size(22.dp),
                        tint = if (state.hasNext) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    )
                }
            }
        }
    }
}
