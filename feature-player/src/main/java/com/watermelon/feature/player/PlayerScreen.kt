package com.watermelon.feature.player

import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult

import androidx.compose.material.icons.filled.Verified
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.watermelon.core.designsystem.layout.adaptiveAlbumArtFraction
import com.watermelon.core.designsystem.layout.adaptiveHorizontalPadding
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.layout.isLandscape
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonRedDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBackClick: () -> Unit,
    onQueueClick: () -> Unit = {},
    onCreatePlaylist: () -> Unit = {},
    onArtistClick: (com.watermelon.domain.model.Artist) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    /** Rewarded video unit for the "1 hour ad-free" offer; blank hides the offer. */
    rewardedAdUnitId: String = "",
    viewModel: PlayerViewModel = hiltViewModel()
) {
    var showAdFreeSheet by remember { mutableStateOf(false) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isOpenedFile = state.currentSongId.startsWith(com.watermelon.domain.model.Song.OPENED_FILE_PREFIX)
    val haptic = LocalHapticFeedback.current

    val isPlaying = state.isPlaying
    var localProgress by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()



    val sleepTimer by viewModel.sleepTimerRemainingSeconds.collectAsStateWithLifecycle()
    val sleepTimerText = sleepTimer?.let {
        val m = it / 60
        val s = it % 60
        "%02d:%02d".format(m, s)
    }
    var showTimerDialog by remember { mutableStateOf(false) }

    val showPlaylistSheet by viewModel.showAddToPlaylistSheet.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playlistMessage by viewModel.addToPlaylistMessage.collectAsStateWithLifecycle()
    val playlistSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(playlistMessage) {
        playlistMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearAddToPlaylistMessage()
        }
    }

    val context = LocalContext.current
    DisposableEffect(isPlaying) {
        val window = (context as? Activity)?.window
        if (isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // "Already downloaded": offer to open the saved song instead of downloading it again.
    val downloadNotice = state.downloadNotice
    LaunchedEffect(downloadNotice) {
        if (!downloadNotice.isNullOrBlank()) {
            val result = snackbarHostState.showSnackbar(downloadNotice, actionLabel = "Open", duration = SnackbarDuration.Short)
            viewModel.clearDownloadNotice()
            if (result == SnackbarResult.ActionPerformed) onOpenDownloads()
        }
    }

    // Observe download errors
    val downloadError = state.downloadErrorMessage
    LaunchedEffect(downloadError) {
        if (!downloadError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(downloadError)
            viewModel.clearDownloadError()
        }
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startDownload()
        } else {
            Toast.makeText(context, "Storage permission optional — download uses app-private folder", Toast.LENGTH_LONG).show()
            viewModel.startDownload()
        }
    }

    fun requestDownload() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.startDownload()
        }
    }

    if (showAdFreeSheet) {
        AdFreeSheet(
            adUnitId = rewardedAdUnitId,
            pauseMusic = {
                val wasPlaying = state.isPlaying
                viewModel.pause()
                wasPlaying
            },
            resumeMusic = { viewModel.resume() },
            onDismiss = { showAdFreeSheet = false }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Now Playing")
                        state.playingFrom?.let { from ->
                            Text(
                                if (from.startsWith("From ", ignoreCase = true)) from else "From $from",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onQueueClick) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue")
                    }
                    if (!state.isPremium && rewardedAdUnitId.isNotBlank()) {
                        AdFreeButton(onClick = { showAdFreeSheet = true })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        val landscape = isLandscape()
        val maxWidth = adaptiveMaxContentWidth()
        val artFraction = adaptiveAlbumArtFraction()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            // 1. Blurred background artwork (Apple Music style)
            AsyncImage(
                model = state.artworkUrl.takeIf { it.isNotBlank() }
                    ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(80.dp)
                    .alpha(0.22f),
                contentScale = ContentScale.Crop
            )

            // 2. Dark gradient overlay to ensure contrast
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.4f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.9f),
                                MaterialTheme.colorScheme.background
                            )
                        )
                    )
            )

            // 3. Scrollable content so it never overflows
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(if (landscape) 16.dp else 40.dp))

                // Artwork Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth(artFraction)
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center
                ) {
                    // Outer glow shadow
                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .scale(1.05f)
                                .clip(RoundedCornerShape(32.dp))
                                .alpha(0.2f)
                                .background(
                                    brush = Brush.radialGradient(
                                        colors = listOf(WatermelonRed, Color.Transparent)
                                    )
                                )
                        )
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxSize()
                            .border(
                                BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
                                RoundedCornerShape(28.dp)
                            ),
                        shape = RoundedCornerShape(28.dp),
                        elevation = CardDefaults.cardElevation(16.dp)
                    ) {
                        AsyncImage(
                            model = state.artworkUrl.takeIf { it.isNotBlank() }
                                ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (landscape) 20.dp else 44.dp))

                // Title & artist, with favorite on the right (where users expect it)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.Start
                ) {
                    Text(
                        text = state.currentTitle.takeIf { it.isNotBlank() } ?: "Unknown Title",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 22.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = state.currentArtist.takeIf { it.isNotBlank() } ?: "Unknown Artist",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                    // Files opened from the phone stay private: no favourites, playlists or downloads.
                    if (!isOpenedFile) IconButton(onClick = { viewModel.toggleFavorite() }) {
                        Icon(
                            imageVector = if (state.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (state.isFavorite) "Remove from favorites" else "Add to favorites",
                            tint = if (state.isFavorite) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (landscape) 16.dp else 28.dp))

                // Seekbar with custom thin tracking
                val currentProgress = remember(state.positionMs, state.durationMs) {
                    if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs.toFloat() else 0f
                }
                val displayProgress = localProgress ?: currentProgress
                var seekJob by remember { mutableStateOf<Job?>(null) }

                Slider(
                    value = displayProgress.coerceIn(0f, 1f),
                    onValueChange = {
                        val progress = it.coerceIn(0f, 1f)
                        localProgress = progress
                        seekJob?.cancel()
                        seekJob = scope.launch {
                            delay(50)
                            if (state.durationMs > 0) {
                                viewModel.seekTo((progress * state.durationMs).toLong())
                            }
                        }
                    },
                    onValueChangeFinished = {
                        seekJob?.cancel()
                        localProgress = null
                    },
                    enabled = state.durationMs > 0 && !state.isRadioStream,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = WatermelonRed,
                        inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)
                    )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        formatDuration(if (localProgress != null) (localProgress!! * state.durationMs).toLong() else state.positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        formatDuration(state.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(if (landscape) 12.dp else 24.dp))

                // Playback controls row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.toggleShuffle() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (state.isShuffleOn) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playPrevious()
                        },
                        enabled = state.hasPrevious,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = "Previous",
                            modifier = Modifier.size(36.dp),
                            tint = if (state.hasPrevious) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        )
                    }

                    // Center Play/Pause button with gradient ring
                    FilledIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.togglePlayPause()
                        },
                        modifier = Modifier.size(76.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = WatermelonRed,
                            contentColor = Color.White
                        ),
                        shape = CircleShape
                    ) {
                        if (state.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                color = Color.White,
                                strokeWidth = 3.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (state.isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(42.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.playNext()
                        },
                        enabled = state.hasNext,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = "Next",
                            modifier = Modifier.size(36.dp),
                            tint = if (state.hasNext) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        )
                    }

                    IconButton(
                        onClick = { viewModel.toggleRepeat() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        val (icon, desc) = when (state.repeatMode) {
                            RepeatMode.ONE -> Icons.Filled.RepeatOne to "Repeat One"
                            else -> Icons.Filled.Repeat to "Repeat"
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = desc,
                            tint = if (state.repeatMode != RepeatMode.NONE) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (landscape) 8.dp else 16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    if (!state.isRadioStream && !isOpenedFile) {
                        PlayerAction(
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            label = "Add",
                            onClick = { viewModel.onAddToPlaylistClick() }
                        )
                        if (state.isDownloading) {
                            Column(
                                modifier = Modifier.width(72.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        progress = { state.downloadProgress.coerceIn(0f, 1f) },
                                        modifier = Modifier.size(26.dp),
                                        strokeWidth = 2.dp,
                                        color = WatermelonRed
                                    )
                                }
                                Text("${(state.downloadProgress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = WatermelonRed)
                            }
                        } else if (state.isDownloaded) {
                            PlayerAction(icon = Icons.Filled.DownloadDone, label = "Downloaded", onClick = { viewModel.startDownload() })
                        } else {
                            PlayerAction(icon = Icons.Filled.Download, label = "Download", onClick = { requestDownload() })
                        }
                    }
                    PlayerAction(
                        icon = Icons.Filled.Timer,
                        label = sleepTimerText ?: "Timer",
                        active = sleepTimerText != null,
                        onClick = { showTimerDialog = true }
                    )
                    if (state.durationMs > 0) {
                        PlayerAction(
                            icon = Icons.Filled.Share,
                            label = "Share",
                            onClick = {
                                val shareText = "Listening to \"${state.currentTitle}\" by ${state.currentArtist} on Watermelon 🍉"
                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, null))
                            }
                        )
                    }
                }

                if (!state.isPremium) {
                    PlayerBannerAd(
                        isPremium = state.isPremium,
                        adUnitId = state.adUnitId,
                        songId = state.currentSongId
                    )
                }



                // Error Card
                if (state.errorMessage != null) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(text = state.errorMessage ?: "", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = { viewModel.retryCurrent() }) {
                                Text("Retry")
                            }
                        }
                    }
                }

                // Lyrics - only shown if available
                val lyrics = state.lyrics
                if (state.isLyricsLoading) {
                    Spacer(modifier = Modifier.height(20.dp))
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = WatermelonRed, strokeWidth = 2.dp)
                } else if (!lyrics.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(20.dp))
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                        )
                    ) {
                        val lyricsScroll = rememberScrollState()
                        Column(
                            modifier = Modifier
                                .padding(16.dp)
                                .verticalScroll(lyricsScroll)
                        ) {
                            Text("Lyrics", style = MaterialTheme.typography.titleMedium, color = WatermelonRed)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(text = lyrics, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                state.artist?.let { artist ->
                    Spacer(modifier = Modifier.height(20.dp))
                    AboutArtistCard(artist = artist, onClick = { onArtistClick(artist) })
                }

                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }

    if (showPlaylistSheet) {
        ModalBottomSheet(
            onDismissRequest = viewModel::onDismissAddToPlaylist,
            sheetState = playlistSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    text = "Add to Playlist",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (playlists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No playlists yet. Create one in Library.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    playlists.forEach { playlist ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    playlist.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                    contentDescription = null,
                                    tint = WatermelonRed
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.onPlaylistSelected(playlist.id)
                                }
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                ListItem(
                    headlineContent = {
                        Text(
                            "Create New Playlist",
                            maxLines = 1,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Create Playlist",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.onDismissAddToPlaylist()
                            onCreatePlaylist()
                        }
                )
            }
        }
    }

    if (showTimerDialog) {
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            title = { Text("Sleep Timer") },
            text = {
                Column {
                    listOf(15, 30, 45, 60).forEach { mins ->
                        TextButton(
                            onClick = {
                                viewModel.startSleepTimer(mins)
                                showTimerDialog = false
                            }
                        ) {
                            Text("$mins minutes")
                        }
                    }
                    if (sleepTimer != null) {
                        TextButton(
                            onClick = {
                                viewModel.cancelSleepTimer()
                                showTimerDialog = false
                            }
                        ) {
                            Text("Cancel Timer", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showTimerDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}

/** Spotify-style "About the artist": banner/photo, name, followers and a short bio. */
@Composable
private fun AboutArtistCard(artist: com.watermelon.domain.model.Artist, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = "Open ${artist.name}", onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.6f)
        ) {
            AsyncImage(
                model = artist.bannerUrl?.takeIf { it.isNotBlank() } ?: artist.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent, Color.Black.copy(alpha = 0.35f))))
            )
            Text(
                "About the artist",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                modifier = Modifier.padding(16.dp)
            )
        }
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = artist.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (artist.verified) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Filled.Verified, contentDescription = "Verified", tint = WatermelonRed, modifier = Modifier.size(18.dp))
                    }
                }
                if (artist.subscriberCount > 0) {
                    Text(
                        "${compactCount(artist.subscriberCount)} subscribers",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        artist.bio?.trim()?.takeIf { it.isNotBlank() }?.let { bio ->
            Text(
                bio,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            )
        }
    }
}

private fun compactCount(n: Long): String = when {
    n >= 10_000_000 -> "%.0fM".format(n / 1_000_000.0)
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.0fK".format(n / 1_000.0)
    else -> n.toString()
}

@Composable
private fun PlayerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false
) {
    val tint = if (active) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier.width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconButton(onClick = onClick) {
            Icon(icon, contentDescription = label, tint = tint)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
