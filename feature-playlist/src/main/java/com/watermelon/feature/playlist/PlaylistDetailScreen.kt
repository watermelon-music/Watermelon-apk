@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.watermelon.feature.playlist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.core.designsystem.layout.adaptiveHorizontalPadding
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.layout.isLandscape
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.model.PlaylistSong
import com.watermelon.domain.model.Song

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    playlistId: String,
    onBackClick: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onShuffleClick: (List<Song>) -> Unit = {},
    onPlayAllClick: (List<Song>) -> Unit = {},
    /** Called with the playlist's name right before any of its songs start playing. */
    onPlayFrom: (String) -> Unit = {},
    viewModel: PlaylistDetailViewModel = hiltViewModel()
) {
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val currentUserId by viewModel.currentUserId.collectAsStateWithLifecycle()
    LaunchedEffect(playlistId) { viewModel.loadPlaylist(playlistId) }
    val context = LocalContext.current
    var songToDelete by remember { mutableStateOf<PlaylistSong?>(null) }

    val songs = playlist?.songs ?: emptyList()
    val isPhonePlaylist = playlist?.source == com.watermelon.domain.model.PlaylistSource.PHONE
    // The owner, a collaborator (friend's collaborative playlist), or a playlist from the phone can edit songs.
    val isOwned = playlist?.ownerId == currentUserId || isPhonePlaylist || playlist?.isSharedWithMe == true
    val isRealOwner = playlist?.ownerId == currentUserId && playlist?.isSharedWithMe != true
    val members by viewModel.members.collectAsStateWithLifecycle()
    val isUpdatingCollab by viewModel.isUpdatingCollab.collectAsStateWithLifecycle()
    // Collaborative controls live behind the people icon next to Share.
    val canBeCollaborative = isRealOwner &&
        playlist?.source != com.watermelon.domain.model.PlaylistSource.BLEND &&
        playlist?.source != com.watermelon.domain.model.PlaylistSource.PHONE
    val showCollabButton = playlist != null && (canBeCollaborative || playlist?.isSharedWithMe == true)
    var showCollab by remember { mutableStateOf(false) }
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val loadState by viewModel.loadState.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedIds.collectAsStateWithLifecycle()
    val downloadMessage by viewModel.downloadMessage.collectAsStateWithLifecycle()
    val blendInfo by viewModel.blendInfo.collectAsStateWithLifecycle()
    val isRefreshingBlend by viewModel.isRefreshingBlend.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(downloadMessage) {
        downloadMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearDownloadMessage()
        }
    }
    // Only show the batch that belongs to this playlist.
    val batch = downloadProgress[playlistId]

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = WatermelonRed
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = playlist?.name ?: "Playlist",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (showCollabButton) {
                        val on = playlist?.isCollaborative == true || playlist?.isSharedWithMe == true
                        IconButton(onClick = { showCollab = true }) {
                            BadgedBox(badge = {
                                if (on && members.size > 1) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ) { Text("${members.size}") }
                                }
                            }) {
                                Icon(
                                    Icons.Filled.Groups,
                                    contentDescription = "Collaborators",
                                    tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    // Playlists from the phone stay on the phone: nothing to share.
                    // Collaborators invite through the owner; everyone else shares a link with its code.
                    if (!isPhonePlaylist && playlist?.isSharedWithMe != true) IconButton(onClick = {
                        viewModel.shareLink { link ->
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                val text = if (playlist?.source == com.watermelon.domain.model.PlaylistSource.BLEND)
                                    "Blend your music with mine on Watermelon 🍉\n$link"
                                else "Listen to \"${playlist?.name ?: "this playlist"}\" on Watermelon 🍉\n$link"
                                putExtra(Intent.EXTRA_TEXT, text)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Playlist"))
                        }
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = "Share")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        val maxWidth = adaptiveMaxContentWidth()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .then(
                    if (maxWidth == androidx.compose.ui.unit.Dp.Unspecified)
                        Modifier.fillMaxWidth()
                    else
                        Modifier.widthIn(max = maxWidth).fillMaxWidth()
                ),
            contentPadding = PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current + 32.dp)
        ) {
            // ── Cover Mosaic Header ──────────────────────────────
            item {
                PlaylistCoverHeader(
                    playlist = playlist,
                    playlistId = playlistId,
                    songs = songs,
                    isOwned = isOwned,
                    onImportClick = {
                        playlist?.let { viewModel.importPlaylist(it) }
                        Toast.makeText(context, "Playlist imported to library! 🍉", Toast.LENGTH_SHORT).show()
                    },
                    onPlayAllClick = { list -> playlist?.name?.let(onPlayFrom); onPlayAllClick(list) },
                    onShuffleClick = { list -> playlist?.name?.let(onPlayFrom); onShuffleClick(list) },
                    allDownloaded = songs.isNotEmpty() && songs.all { it.songId in downloadedIds },
                    isDownloading = batch != null && !batch.isFinished,
                    onDownloadClick = { viewModel.downloadPlaylist() },
                    showDownload = !isPhonePlaylist
                )
            }

            // ── Blend: both people's photos ───────────────────────
            blendInfo?.let { info ->
                item(key = "blend_members") {
                    BlendMembersCard(info, isRefreshing = isRefreshingBlend, onRefresh = { viewModel.refreshBlend() })
                }
            }

            // ── Non-music items (podcasts, trailers, vlogs…) in an owned playlist ──
            val nonMusic = songs.filter { !com.watermelon.domain.importer.MusicFilter.isMusic(it.title) }
            if (isOwned && nonMusic.isNotEmpty()) {
                item(key = "non_music") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.sm),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (nonMusic.size == 1) "1 item here isn't a song" else "${nonMusic.size} items here aren't songs",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.removeNonMusic() }) { Text("Remove") }
                        }
                    }
                }
            }

            // ── Playlist download progress ────────────────────────
            if (batch != null) {
                item {
                    PlaylistDownloadCard(
                        progress = batch,
                        onCancel = { viewModel.cancelDownload() },
                        onRetry = { viewModel.retryFailedDownloads() }
                    )
                }
            }

            // ── Songs list label ──────────────────────────────────
            if (songs.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Songs",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${songs.size} tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // ── Empty state ──────────────────────────────────────
            if (songs.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = null,
                                modifier = Modifier.size(72.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            if (loadState == PlaylistDetailViewModel.LoadState.LOADING) {
                                androidx.compose.material3.CircularProgressIndicator(color = WatermelonRed)
                            } else {
                                Text(
                                    text = when (loadState) {
                                        PlaylistDetailViewModel.LoadState.FAILED -> "Couldn't load this playlist"
                                        PlaylistDetailViewModel.LoadState.GONE -> "This playlist was deleted"
                                        else -> "No songs yet"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                if (loadState == PlaylistDetailViewModel.LoadState.READY) Text(
                                    text = "Add songs from Search or Home",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                                if (loadState == PlaylistDetailViewModel.LoadState.FAILED) TextButton(onClick = { viewModel.loadPlaylist(playlistId) }) {
                                    Text("Try again", color = WatermelonRed)
                                }
                            }
                        }
                    }
                }
            }

            // ── Song rows with index ─────────────────────────────
            // Stable keys (the same song may appear twice) let rows glide into place on removal.
            val songKeys = songs.runningFold(emptyMap<String, Int>() to "") { (seen, _), s ->
                val n = (seen[s.songId] ?: 0) + 1
                (seen + (s.songId to n)) to "${s.songId}#$n"
            }.drop(1).map { it.second }
            itemsIndexed(songs, key = { i, _ -> songKeys[i] }) { index, song ->
                Box(Modifier.animateItemPlacement(androidx.compose.animation.core.tween(260))) {
                PlaylistSongItem(
                    index = index + 1,
                    song = song,
                    onClick = {
                        val allSongs = songs.map { it.toSong() }
                        playlist?.name?.let(onPlayFrom)
                        onSongClick(song.toSong(), allSongs)
                    },
                    onDelete = if (isOwned) { { songToDelete = song } } else null
                )
                }
            }
        }
        }
    }

    if (songToDelete != null) {
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { songToDelete = null },
            title = { Text("Remove Song") },
            text = { Text("Remove \"${songToDelete?.title}\" from this playlist?") },
            confirmButton = {
                TextButton(onClick = {
                    songToDelete?.let { viewModel.removeSong(playlistId, it.songId) }
                    songToDelete = null
                }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { songToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCollab && playlist != null) {
        val p = playlist!!
        ModalBottomSheet(
            onDismissRequest = { showCollab = false },
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                CollaborativeCard(
                    playlist = p,
                    isOwner = canBeCollaborative,
                    members = members,
                    isUpdating = isUpdatingCollab,
                    onToggle = viewModel::setCollaborative,
                    onInvite = {
                        viewModel.collabInviteLink()?.let { link ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Add songs to \"${p.name}\" with me on Watermelon 🍉\n$link")
                            }
                            context.startActivity(Intent.createChooser(send, "Invite to playlist"))
                        }
                    },
                    onLeave = { showCollab = false; viewModel.leaveCollaborative(onBackClick) },
                    onAddByUsername = viewModel::addCollaborator
                )
            }
        }
    }
}

@Composable
private fun PlaylistCoverHeader(
    playlist: com.watermelon.domain.model.Playlist?,
    playlistId: String,
    songs: List<PlaylistSong>,
    isOwned: Boolean,
    onImportClick: () -> Unit,
    onPlayAllClick: (List<Song>) -> Unit,
    onShuffleClick: (List<Song>) -> Unit,
    allDownloaded: Boolean,
    isDownloading: Boolean,
    onDownloadClick: () -> Unit,
    /** False for playlists from the phone: their songs are files already. */
    showDownload: Boolean = true
) {
    Box(Modifier.fillMaxWidth()) {
        // A nature scene of its own for every playlist (drawn on the phone, no downloads).
        com.watermelon.core.designsystem.component.NatureScene(
            seed = playlistId,
            modifier = Modifier.matchParentSize()
        )
        // Darker towards the songs, so the text is readable and the scene ends softly.
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.6f), MaterialTheme.colorScheme.background))
            )
        )

        Column(Modifier.fillMaxWidth().padding(horizontal = adaptiveHorizontalPadding(), vertical = 16.dp)) {
            // Cover with the name right beside it
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(songs, Modifier.size(if (isLandscape()) 88.dp else 112.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = playlist?.name ?: "Playlist",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold, color = Color.White),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    val origin = playlist?.source?.takeIf { it != com.watermelon.domain.model.PlaylistSource.CREATED }?.label
                    Text(
                        text = listOfNotNull(origin, if (songs.size == 1) "1 song" else "${songs.size} songs").joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium.copy(color = Color.White.copy(alpha = 0.8f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Waveform code
                    playlist?.id?.let { pid ->
                        val blocks = listOf('▁', '▂', '▃', '▄', '▅', '▆', '▇', '█')
                        val code = remember(pid) {
                            val random = kotlin.random.Random(pid.hashCode())
                            buildString { for (i in 0 until 10) append(blocks[random.nextInt(blocks.size)]) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = code,
                            style = MaterialTheme.typography.bodySmall.copy(color = Color.White.copy(alpha = 0.6f)),
                            letterSpacing = 2.sp,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // Play, Shuffle, Download
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        val songsList = songs.map { it.toSong() }
                        if (songsList.isNotEmpty()) onPlayAllClick(songsList)
                    },
                    modifier = Modifier.weight(1f).height(46.dp),
                    enabled = songs.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed, contentColor = Color.White),
                    shape = CircleShape
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play All", modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Play", fontWeight = FontWeight.Bold)
                }
                val outline = ButtonDefaults.outlinedButtonBorder.copy(brush = androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.5f)))
                OutlinedIconButton(
                    onClick = {
                        val songsList = songs.map { it.toSong() }
                        if (songsList.isNotEmpty()) onShuffleClick(songsList)
                    },
                    modifier = Modifier.size(46.dp),
                    enabled = songs.isNotEmpty(),
                    border = outline
                ) {
                    Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle", tint = Color.White, modifier = Modifier.size(21.dp))
                }
                if (showDownload) OutlinedIconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier.size(46.dp),
                    enabled = songs.isNotEmpty() && !isDownloading,
                    border = outline
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(
                            if (allDownloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                            contentDescription = if (allDownloaded) "Playlist downloaded" else "Download playlist",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
            if (!isOwned && playlist != null) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onImportClick,
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    border = ButtonDefaults.outlinedButtonBorder.copy(brush = androidx.compose.ui.graphics.SolidColor(WatermelonRed)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    shape = CircleShape
                ) { Text("Add to Library", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Four different covers make a grid; with fewer, one cover fills the square. */
@Composable
private fun PlaylistCover(songs: List<PlaylistSong>, modifier: Modifier) {
    val covers = songs.mapNotNull { it.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (covers.isEmpty()) Icon(
            Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        ) else if (covers.size < 4) AsyncImage(covers[0], null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize()) {
            covers.chunked(2).forEach { pair ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    pair.forEach { AsyncImage(it, null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop) }
                }
            }
        }
    }
}

internal fun PlaylistSong.toSong(): Song = Song(
    id = songId,
    title = title,
    artistId = "",
    artistName = artist,
    albumId = null,
    albumName = null,
    durationMs = 0L,
    coverUrl = coverUrl,
    audioUrl = audioUrl,
    genre = "",
    releaseDate = ""
)

@Composable
private fun PlaylistSongItem(
    index: Int,
    song: PlaylistSong,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = adaptiveHorizontalPadding(), end = adaptiveHorizontalPadding() - 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$index",
            modifier = Modifier.widthIn(min = 24.dp),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(modifier = Modifier.width(6.dp))

        // Cover art
        AsyncImage(
            model = song.coverUrl ?: com.watermelon.core.designsystem.R.drawable.app_logo,
            contentDescription = song.title,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )

        Spacer(modifier = Modifier.width(10.dp))

        // Title + artist
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title.takeIf { it.isNotBlank() } ?: "Unknown",
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = song.artist.takeIf { it.isNotBlank() } ?: "Unknown Artist",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Delete button
        if (onDelete != null) {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Remove",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** "Downloading: <playlist>" with totals, the current song and cancel / retry actions. */
@Composable
private fun PlaylistDownloadCard(
    progress: com.watermelon.domain.model.PlaylistDownloadProgress,
    onCancel: () -> Unit,
    onRetry: () -> Unit
) {
    val done = progress.alreadyDownloaded + progress.completed
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.sm),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                when {
                    progress.cancelled -> "Download stopped"
                    progress.isFinished -> "Download finished"
                    else -> "Downloading: ${progress.playlistName}"
                },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { if (progress.total > 0) done.toFloat() / progress.total else 0f },
                color = WatermelonRed,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Total ${progress.total} · Already downloaded ${progress.alreadyDownloaded} · Completed ${progress.completed} · Remaining ${progress.remaining}" +
                    if (progress.failed > 0) " · Failed ${progress.failed}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            progress.currentTitle?.let { title ->
                Spacer(Modifier.height(6.dp))
                val pct = progress.currentProgress?.let { " · ${(it * 100).toInt()}%" } ?: ""
                Text(
                    "Now: $title$pct",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!progress.isFinished || progress.failed > 0) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!progress.isFinished) {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                    if (progress.failed > 0 && progress.isFinished) {
                        TextButton(onClick = onRetry) { Text("Retry ${progress.failed} failed") }
                    }
                }
            }
        }
    }
}

/** "You + Friend" with both profile photos overlapping, when it was refreshed, and Refresh. */
@Composable
private fun BlendMembersCard(
    info: com.watermelon.domain.model.BlendInfo,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.sm),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
    ) {
        Row(
            Modifier
                .background(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BlendAvatars(info.myAvatarUrl, info.myName, info.partnerAvatarUrl, info.partnerName, size = 44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${info.myName} + ${info.partnerName}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val updated = info.lastRefreshedAt?.let { at ->
                    val days = ((System.currentTimeMillis() - at) / 86_400_000L).toInt()
                    when (days) {
                        0 -> "Updated today"
                        1 -> "Updated yesterday"
                        else -> "Updated $days days ago"
                    } + " · refreshes every ${com.watermelon.domain.model.BlendInfo.REFRESH_DAYS} days"
                }
                Text(
                    when {
                        !info.includesPartner -> "Waiting for ${info.partnerName} to open Watermelon; their songs join on the next refresh"
                        updated != null -> updated
                        else -> "Songs you both like come first"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }
            if (info.blendId.isNotEmpty()) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        Modifier.padding(horizontal = 12.dp).size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    FilledTonalButton(
                        onClick = onRefresh,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp)
                    ) { Text("Refresh", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}

/** Two round profile photos, the friend's tucked behind; initials when there's no photo. */
@Composable
internal fun BlendAvatars(
    myAvatarUrl: String?,
    myName: String,
    partnerAvatarUrl: String?,
    partnerName: String,
    size: androidx.compose.ui.unit.Dp
) {
    Box(Modifier.width(size * 1.6f).height(size)) {
        BlendAvatar(partnerAvatarUrl, partnerName, size, Modifier.align(Alignment.CenterEnd))
        BlendAvatar(myAvatarUrl, myName, size, Modifier.align(Alignment.CenterStart))
    }
}

@Composable
private fun BlendAvatar(url: String?, name: String, size: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    Box(
        modifier
            .size(size)
            .border(2.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            .padding(2.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.trim().take(1).uppercase(),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
        )
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(CircleShape)
            )
        }
    }
}

/** Owner: switch, members and invite. Collaborator: who owns it, and Leave. */
@Composable
private fun CollaborativeCard(
    playlist: com.watermelon.domain.model.Playlist,
    isOwner: Boolean,
    members: List<com.watermelon.domain.model.PlaylistMember>,
    isUpdating: Boolean,
    onToggle: (Boolean) -> Unit,
    onInvite: () -> Unit,
    onLeave: () -> Unit,
    onAddByUsername: (String, () -> Unit) -> Unit = { _, _ -> }
) {
    var confirmLeave by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.sm),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Collaborative", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    val owner = members.firstOrNull { it.isOwner }?.name
                    Text(
                        when {
                            !isOwner -> "You can add and remove songs" + (owner?.let { " · by $it" } ?: "")
                            playlist.isCollaborative -> "Friends with the link can add and remove songs"
                            else -> "Let friends add songs to this playlist"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isOwner) {
                    if (isUpdating) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Switch(
                            checked = playlist.isCollaborative,
                            onCheckedChange = onToggle,
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }
            if (isOwner && !playlist.isCollaborative) {
                Spacer(Modifier.height(12.dp))
                AddByUsernameRow(
                    value = username,
                    onValueChange = { username = it },
                    enabled = !isUpdating,
                    onAdd = { onAddByUsername(username) { username = "" } }
                )
            }
            if (playlist.isCollaborative || !isOwner) {
                if (members.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        members.take(6).forEachIndexed { i, m ->
                            Box(
                                Modifier
                                    .padding(start = if (i == 0) 0.dp else 0.dp)
                                    .offset(x = (-8 * i).dp)
                                    .size(30.dp)
                                    .border(2.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(m.name.take(1).uppercase(), color = Color.White, style = MaterialTheme.typography.labelMedium)
                                if (!m.avatarUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = m.avatarUrl,
                                        contentDescription = m.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.matchParentSize().clip(CircleShape)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (members.size == 1) "Only you so far" else "${members.size} people",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (isOwner) {
                    AddByUsernameRow(
                        value = username,
                        onValueChange = { username = it },
                        enabled = !isUpdating,
                        onAdd = { onAddByUsername(username) { username = "" } }
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onInvite,
                        enabled = !isUpdating,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Invite friends", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary), border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)), 
                        onClick = { confirmLeave = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Leave playlist", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shape = com.watermelon.core.designsystem.component.WatermelonDialogShape,
            title = { Text("Leave \"${playlist.name}\"?") },
            text = { Text("You won't be able to add or remove songs any more. The playlist stays with its owner, and they and the other collaborators will get a notification.") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave() }) {
                    Text("Leave", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text("Cancel", color = MaterialTheme.colorScheme.primary) }
            }
        )
    }
}

/** "Add by username": a themed field and an Add button. */
@Composable
private fun AddByUsernameRow(value: String, onValueChange: (String) -> Unit, enabled: Boolean, onAdd: () -> Unit) {
    val ok = com.watermelon.domain.importer.Usernames.looksLikeUsername(value)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text("Friend's username") },
            leadingIcon = { Text("@", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
            singleLine = true,
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (ok) onAdd() }),
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onAdd,
            enabled = enabled && ok,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier.height(56.dp)
        ) { Text("Add", fontWeight = FontWeight.SemiBold) }
    }
}
