@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.watermelon.feature.library

import com.watermelon.core.designsystem.component.PlaylistSourceBadge
import com.watermelon.core.designsystem.component.pressable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.watermelon.core.designsystem.theme.WatermelonRed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import android.content.Intent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import android.os.Environment
import com.watermelon.core.designsystem.animation.ShimmerCard
import com.watermelon.core.designsystem.layout.adaptiveHorizontalPadding
import com.watermelon.core.designsystem.layout.adaptiveListMinSize
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.Song
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onBackClick: () -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onCreatePlaylist: () -> Unit,
    onNavigateToPremium: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val downloadedSongs by viewModel.downloadedSongs.collectAsStateWithLifecycle()
    val canCreate by viewModel.canCreatePlaylist.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val createMessage by viewModel.createMessage.collectAsStateWithLifecycle()
    val userPlan by viewModel.userPlan.collectAsStateWithLifecycle()
    val isPremium = userPlan != com.watermelon.domain.model.SubscriptionPlan.FREE || com.watermelon.core.designsystem.ads.rememberAdFree()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showPaywall by rememberSaveable { mutableStateOf(false) }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }
    var importText by rememberSaveable { mutableStateOf("") }
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val pendingImport by viewModel.pendingImport.collectAsStateWithLifecycle()
    val onPhoneImported: (Playlist) -> Unit = { playlist ->
        showImportDialog = false
        onPlaylistClick(playlist)
    }
    val pickPhoneSongs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importFromPhoneFiles(uris.map { it.toString() }, onPhoneImported)
    }
    val pickPlaylistFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.importPhonePlaylistFile(it.toString(), onPhoneImported) }
    }
    val requestMusicPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pickPlaylistFile.launch(PLAYLIST_FILE_TYPES)
    }
    val clipboard = LocalClipboardManager.current
    val createdCount by viewModel.createdCount.collectAsStateWithLifecycle()
    var showNewSheet by rememberSaveable { mutableStateOf(false) }
    var showBlendSheet by rememberSaveable { mutableStateOf(false) }
    var blendText by rememberSaveable { mutableStateOf("") }
    val isBlending by viewModel.isBlending.collectAsStateWithLifecycle()
    val blendRequestsIn by viewModel.blendRequestsIn.collectAsStateWithLifecycle()
    val blendRequestsOut by viewModel.blendRequestsOut.collectAsStateWithLifecycle()
    val pendingBlend by viewModel.pendingBlend.collectAsStateWithLifecycle()
    val pendingShared by viewModel.pendingShared.collectAsStateWithLifecycle()

    // A Watermelon playlist link/QR opened from outside: open it if it's ours, else add a copy.
    LaunchedEffect(pendingShared) {
        pendingShared?.let { link ->
            viewModel.consumePendingShared()
            viewModel.addSharedPlaylist(link) { playlist -> onPlaylistClick(playlist) }
        }
    }
    val scope = rememberCoroutineScope()

    // An opened Blend invite link (watermelon://blend/<id>) opens the Blend sheet, pre-filled.
    LaunchedEffect(pendingBlend) {
        pendingBlend?.let {
            selectedTab = 1
            blendText = it
            showBlendSheet = true
            viewModel.consumePendingBlend()
        }
    }

    // A link shared into Watermelon from the YouTube/Spotify app opens the import dialog.
    LaunchedEffect(pendingImport) {
        pendingImport?.let {
            selectedTab = 0
            importText = it
            showImportDialog = true
            viewModel.consumePendingImport()
        }
    }

    /** One scanner for every Watermelon QR: friend's playlist, Blend invite, or a Spotify/YouTube link. */
    fun scanQrCode() {
        val options = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context, options)
            .startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue.orEmpty()
                when {
                    PlaylistLinks.sharedPlaylist(raw) != null ->
                        viewModel.addSharedPlaylist(raw) { playlist -> onPlaylistClick(playlist) }
                    raw.contains("/blend/") || raw.startsWith("watermelon://blend") -> {
                        blendText = raw
                        showBlendSheet = true
                    }
                    PlaylistLinks.findSupportedLink(raw) != null -> {
                        importText = raw
                        showImportDialog = true
                    }
                    else -> scope.launch { snackbarHostState.showSnackbar("That QR code isn't a playlist") }
                }
            }
            .addOnFailureListener { e ->
                scope.launch { snackbarHostState.showSnackbar(e.message ?: "Couldn't open the scanner") }
            }
    }

    fun openImportDialog() {
        // Pre-fill from the clipboard when the user just copied a playlist link.
        val clip = clipboard.getText()?.text.orEmpty()
        importText = PlaylistLinks.findSupportedLink(clip) ?: importText
        showImportDialog = true
    }

    LaunchedEffect(createMessage) {
        createMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearCreateMessage()
        }
    }
    val tabs = listOf("Playlists", "Blend", "Favorites", "Feed", "Downloads")
    val tabIcons = listOf(
        Icons.AutoMirrored.Filled.QueueMusic,
        Icons.Filled.Shuffle,
        Icons.Filled.Favorite,
        Icons.Filled.History,
        Icons.Filled.Download
    )

    var showDeleteDialog by rememberSaveable { mutableStateOf<Playlist?>(null) }
    var showEditDialog by rememberSaveable { mutableStateOf<Playlist?>(null) }
    var showQrDialog by rememberSaveable { mutableStateOf<Playlist?>(null) }
    var shareMessage by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Your Library") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                Column(
                    // Sit above the floating mini-player instead of under it.
                    modifier = Modifier.padding(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FloatingActionButton(
                        onClick = { showNewSheet = true },
                        containerColor = MaterialTheme.colorScheme.primary
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "New playlist",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        LibraryScreenContent(
            paddingValues = paddingValues,
            selectedTab = selectedTab,
            isPremium = isPremium,
            isLoading = isLoading,
            playlists = playlists,
            favorites = favorites,
            recentlyPlayed = recentlyPlayed,
            downloadedSongs = downloadedSongs,
            onPlaylistClick = onPlaylistClick,
            onSongClick = onSongClick,
            onCreatePlaylist = { if (canCreate) onCreatePlaylist() else showPaywall = true },
            onDeleteDownload = { viewModel.deleteDownload(it.id) },
            onPlayPlaylist = { playlist -> 
                // Just map it and trigger the click on the first song to queue the whole playlist
                val songs = playlist.songs.map { 
                    Song(
                        id = it.songId,
                        title = it.title,
                        artistId = "",
                        artistName = it.artist,
                        albumId = null,
                        albumName = null,
                        durationMs = 0L,
                        coverUrl = it.coverUrl,
                        audioUrl = it.audioUrl,
                        genre = "",
                        releaseDate = ""
                    ) 
                }
                if (songs.isNotEmpty()) {
                    onSongClick(songs.first(), songs)
                }
            },
            onShufflePlaylist = { onPlaylistClick(it) },
            onSharePlaylist = { playlist ->
                if (playlist.source == com.watermelon.domain.model.PlaylistSource.BLEND) {
                    viewModel.shareBlend { link ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Blend your music with mine on Watermelon 🍉\n$link")
                        }
                        context.startActivity(Intent.createChooser(send, "Share Blend"))
                    }
                } else viewModel.sharePlaylist(playlist.id) { code ->
                    shareMessage = "Share code: $code"
                    val shareText = "Listen to \"${playlist.name}\" on Watermelon 🍉\n" +
                        viewModel.shareLink(playlist.id, code)
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    val shareIntent = Intent.createChooser(sendIntent, "Share Playlist")
                    context.startActivity(shareIntent)
                }
            },
            onEditPlaylist = { showEditDialog = it },
            // A QR without the share code would say "private" when scanned, so make sure it has one.
            onShowQr = { playlist ->
                if (playlist.shareCode != null) showQrDialog = playlist
                else viewModel.sharePlaylist(playlist.id) { code -> showQrDialog = playlist.copy(shareCode = code) }
            },
            onDeletePlaylist = { showDeleteDialog = it },
            onTabSelected = { selectedTab = it; if (it == 1) viewModel.refreshRequests() },
            // Collaboration invites show here too, so ones cleared from the bell can still be answered.
            blendRequestsIn = blendRequestsIn,
            blendRequestsOut = blendRequestsOut.filter { it.kind == com.watermelon.domain.model.FriendRequest.Kind.BLEND },
            onRespondBlend = viewModel::respondToBlend,
            onCancelRequest = viewModel::cancelRequest,
            onStartBlend = { showBlendSheet = true },
            tabs = tabs,
            tabIcons = tabIcons
        )
    }

    if (showDeleteDialog != null) {
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { showDeleteDialog = null },
            title = { Text(deleteTitle(showDeleteDialog!!)) },
            text = { Text(deleteWarning(showDeleteDialog!!)) },
            confirmButton = {
                val leaving = showDeleteDialog?.isSharedWithMe == true
                TextButton(onClick = {
                    showDeleteDialog?.let { viewModel.deletePlaylist(it.id) }
                    showDeleteDialog = null
                }) {
                    Text(if (leaving) "Leave" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showNewSheet) {
        NewPlaylistSheet(
            createdCount = createdCount,
            onBlend = { showNewSheet = false; showBlendSheet = true },
            onCreate = {
                showNewSheet = false
                if (canCreate) onCreatePlaylist() else showPaywall = true
            },
            onImport = { showNewSheet = false; openImportDialog() },
            onScan = { showNewSheet = false; scanQrCode() },
            onDismiss = { showNewSheet = false }
        )
    }

    if (showImportDialog) {
        ImportPlaylistSheet(
            text = importText,
            onTextChange = { importText = it },
            isImporting = isImporting,
            onImport = {
                viewModel.importFromLink(importText, onFailed = { showImportDialog = false }) { playlist ->
                    showImportDialog = false
                    importText = ""
                    onPlaylistClick(playlist)
                }
            },
            onPickPhoneSongs = { pickPhoneSongs.launch(arrayOf("audio/*")) },
            onPickPhonePlaylistFile = {
                // Ask for music access first so entries can be found on the phone; either answer continues.
                if (viewModel.hasPhoneMusicPermission()) pickPlaylistFile.launch(PLAYLIST_FILE_TYPES)
                else requestMusicPermission.launch(
                    if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
                    else android.Manifest.permission.READ_EXTERNAL_STORAGE
                )
            },
            onDismiss = { showImportDialog = false }
        )
    }

    if (showBlendSheet) {
        BlendSheet(
            joinText = blendText,
            onJoinTextChange = { blendText = it },
            isBlending = isBlending,
            onShareInvite = {
                scope.launch {
                    val link = viewModel.blendInviteLink() ?: return@launch
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Let's Blend our music on Watermelon 🍉 Open this to mix our playlists:\n$link")
                    }
                    context.startActivity(Intent.createChooser(send, "Invite to Blend"))
                }
            },
            onJoin = {
                viewModel.joinBlend(blendText, onFailed = { showBlendSheet = false }) { playlist ->
                    showBlendSheet = false
                    blendText = ""
                    onPlaylistClick(playlist)
                }
            },
            onDismiss = { showBlendSheet = false }
        )
    }

    if (showPaywall) {
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { showPaywall = false },
            title = { Text("Playlist limit reached") },
            text = {
                Text("You can create up to ${com.watermelon.domain.model.PlaylistSource.CREATED_LIMIT} playlists (Blends count too). Imports from Spotify, YouTube and YouTube Music are unlimited. Delete one to make room.")
            },
            confirmButton = {
                TextButton(onClick = { showPaywall = false }) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPaywall = false
                    onNavigateToPremium()
                }) {
                    Text("About Premium")
                }
            }
        )
    }

    if (showEditDialog != null) {
        var editName by rememberSaveable { mutableStateOf(showEditDialog?.name ?: "") }
        var editDesc by rememberSaveable { mutableStateOf(showEditDialog?.description ?: "") }
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { showEditDialog = null },
            title = { Text("Edit Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(), value = editName, onValueChange = { editName = it }, label = { Text("Name") })
                    OutlinedTextField(colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(), value = editDesc, onValueChange = { editDesc = it }, label = { Text("Description") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showEditDialog?.let { viewModel.editPlaylist(it.id, editName, editDesc.takeIf { it.isNotBlank() }) }
                    showEditDialog = null
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    shareMessage?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3000)
            shareMessage = null
        }
        Snackbar(
            modifier = Modifier.padding(16.dp),
            action = {
                TextButton(onClick = { shareMessage = null }) {
                    Text("Dismiss")
                }
            }
        ) { Text(msg) }
    }

    showQrDialog?.let { playlist ->
        // The share code lets a friend's scan copy this playlist even though it is private.
        val deepLink = viewModel.shareLink(playlist.id, playlist.shareCode.orEmpty())
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { showQrDialog = null },
            title = { Text("${playlist.name} — QR Code") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val bitmap = remember(deepLink) { generateQrBitmap(deepLink, 512) }
                    bitmap?.let {
                        androidx.compose.foundation.Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "QR Code",
                            modifier = Modifier.size(200.dp)
                        )
                    } ?: Text("Failed to generate QR")
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(deepLink, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        val path = android.provider.MediaStore.Images.Media.insertImage(
                            context.contentResolver, generateQrBitmap(deepLink, 512), "qr_${playlist.id}", null
                        )
                        putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(path))
                        putExtra(Intent.EXTRA_TEXT, "Scan this QR to open ${playlist.name} on Watermelon\n$deepLink")
                    }
                    context.startActivity(Intent.createChooser(sendIntent, "Share QR"))
                }) {
                    Text("Share")
                }
            },
            dismissButton = {
                TextButton(onClick = { showQrDialog = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
fun LibraryScreenContent(
    paddingValues: PaddingValues,
    selectedTab: Int,
    isPremium: Boolean,
    isLoading: Boolean,
    playlists: List<Playlist>,
    favorites: List<Song>,
    recentlyPlayed: List<Song>,
    downloadedSongs: List<Song>,
    onPlaylistClick: (Playlist) -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onCreatePlaylist: () -> Unit,
    onPlayPlaylist: (Playlist) -> Unit,
    onShufflePlaylist: (Playlist) -> Unit,
    onSharePlaylist: (Playlist) -> Unit,
    onEditPlaylist: (Playlist) -> Unit,
    onShowQr: (Playlist) -> Unit,
    onDeletePlaylist: (Playlist) -> Unit,
    onDeleteDownload: (Song) -> Unit,
    onTabSelected: (Int) -> Unit,
    blendRequestsIn: List<com.watermelon.domain.model.FriendRequest> = emptyList(),
    blendRequestsOut: List<com.watermelon.domain.model.FriendRequest> = emptyList(),
    onRespondBlend: (com.watermelon.domain.model.FriendRequest, Boolean) -> Unit = { _, _ -> },
    onCancelRequest: (com.watermelon.domain.model.FriendRequest) -> Unit = {},
    onStartBlend: () -> Unit = {},
    tabs: List<String>,
    tabIcons: List<androidx.compose.ui.graphics.vector.ImageVector>
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues)
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(tabs.size) { index ->
                val isSelected = selectedTab == index
                val chipColor = if (isSelected) WatermelonRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                val contentColor = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(chipColor)
                        .clickable { onTabSelected(index) }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = tabIcons[index],
                            contentDescription = tabs[index],
                            modifier = Modifier.size(16.dp),
                            tint = contentColor
                        )
                        Text(
                            text = tabs[index],
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = contentColor
                        )
                    }
                }
            }
        }

        when (selectedTab) {
            0 -> if (isLoading && playlists.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    repeat(5) { ShimmerCard(height = 72.dp) }
                }
            } else PlaylistList(
                // Blends live on their own tab.
                playlists = playlists.filter { it.source != com.watermelon.domain.model.PlaylistSource.BLEND },
                isPremium = isPremium,
                onPlaylistClick = onPlaylistClick,
                onPlayPlaylist = onPlayPlaylist,
                onShufflePlaylist = onShufflePlaylist,
                onSharePlaylist = onSharePlaylist,
                onEditPlaylist = onEditPlaylist,
                onShowQr = onShowQr,
                onDeletePlaylist = onDeletePlaylist,
                onCreatePlaylist = onCreatePlaylist,
                modifier = Modifier.fillMaxSize()
            )
            1 -> BlendTab(
                blends = playlists.filter { it.source == com.watermelon.domain.model.PlaylistSource.BLEND },
                incoming = blendRequestsIn,
                outgoing = blendRequestsOut,
                isPremium = isPremium,
                onStartBlend = onStartBlend,
                onRespond = onRespondBlend,
                onCancel = onCancelRequest,
                onPlaylistClick = onPlaylistClick,
                onPlayPlaylist = onPlayPlaylist,
                onShufflePlaylist = onShufflePlaylist,
                onSharePlaylist = onSharePlaylist,
                onEditPlaylist = onEditPlaylist,
                onShowQr = onShowQr,
                onDeletePlaylist = onDeletePlaylist,
                onCreatePlaylist = onStartBlend
            )
            2 -> SongList(
                songs = favorites,
                onSongClick = { onSongClick(it, favorites) },
                emptyText = "No favorites yet",
                modifier = Modifier.fillMaxSize()
            )
            3 -> FeedContent(
                recentlyPlayed = recentlyPlayed,
                onSongClick = { onSongClick(it, recentlyPlayed) },
                modifier = Modifier.fillMaxSize()
            )
            4 -> DownloadsPlaceholder(
                downloadedSongs = downloadedSongs,
                onPlaySong = { song -> onSongClick(song, downloadedSongs) },
                onDeleteDownload = onDeleteDownload
            )
        }
    }
}

@Composable
private fun PlaylistList(
    playlists: List<Playlist>,
    isPremium: Boolean,
    onPlaylistClick: (Playlist) -> Unit,
    onPlayPlaylist: (Playlist) -> Unit,
    onShufflePlaylist: (Playlist) -> Unit,
    onSharePlaylist: (Playlist) -> Unit,
    onEditPlaylist: (Playlist) -> Unit,
    onShowQr: (Playlist) -> Unit,
    onDeletePlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (playlists.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "No playlists yet",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Create, import or Blend a playlist with the + button",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onCreatePlaylist,
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create Playlist")
                }
            }
        }
    } else {
        LazyVerticalGrid(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
            columns = GridCells.Adaptive(minSize = adaptiveListMinSize()),
            modifier = modifier.padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.md),
            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            gridItemsIndexed(playlists, key = { _, p -> p.id }) { index, playlist ->
                var menuExpanded by remember { mutableStateOf(false) }

                // One consistent dark card with a soft red edge (the old alternating
                // white/pink cards clashed with the dark theme).
                val cardGradient = Brush.horizontalGradient(
                    listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant, WatermelonRed.copy(alpha = 0.22f))
                )
                val onCardColor = MaterialTheme.colorScheme.onSurface
                val subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant

                Card(
                    modifier = Modifier
                        .animateItemPlacement(androidx.compose.animation.core.tween(260))
                        .fillMaxWidth()
                        .pressable(onClickLabel = "Open ${playlist.name}") { onPlaylistClick(playlist) },
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(0.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cardGradient)
                    ) {
                        Row(
                            modifier = Modifier.padding(WatermelonSpacing.md),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                PlaylistCoverGrid(
                                    songs = playlist.songs,
                                    modifier = Modifier.size(64.dp)
                                )
                                PlaylistSourceBadge(
                                    source = playlist.source,
                                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 5.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(WatermelonSpacing.md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                    ),
                                    color = onCardColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val origin = when (playlist.source) {
                                    com.watermelon.domain.model.PlaylistSource.CREATED -> null
                                    com.watermelon.domain.model.PlaylistSource.BLEND -> "Blend"
                                    else -> playlist.source.label
                                }
                                Text(
                                    text = listOfNotNull(origin, if (playlist.songs.size == 1) "1 song" else "${playlist.songs.size} songs").joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subtitleColor,
                                    maxLines = 1
                                )
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = "More",
                                        tint = onCardColor
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Play") },
                                        onClick = { menuExpanded = false; onPlayPlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Shuffle") },
                                        onClick = { menuExpanded = false; onShufflePlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share") },
                                        onClick = { menuExpanded = false; onSharePlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit") },
                                        onClick = { menuExpanded = false; onEditPlaylist(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Show QR") },
                                        onClick = { menuExpanded = false; onShowQr(playlist) }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when {
                                                    playlist.isSharedWithMe -> "Leave playlist"
                                                    playlist.source == com.watermelon.domain.model.PlaylistSource.BLEND -> "Delete Blend"
                                                    else -> "Delete"
                                                },
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = { menuExpanded = false; onDeletePlaylist(playlist) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                if (!isPremium) {
                    LibraryAdCard("ca-app-pub-2012618948788123/8054753408")
                }
            }
        }
    }
}

@Composable
private fun PlaylistCoverGrid(
    songs: List<com.watermelon.domain.model.PlaylistSong>,
    modifier: Modifier = Modifier
) {
    val covers = songs.mapNotNull { it.coverUrl }.take(4)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        when (covers.size) {
            0 -> {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.Center).size(32.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
            1 -> {
                AsyncImage(model = covers[0], contentDescription = null, modifier = Modifier.fillMaxSize())
            }
            2 -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(model = covers[0], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                    AsyncImage(model = covers[1], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
            3 -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(model = covers[0], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        AsyncImage(model = covers[1], contentDescription = null, modifier = Modifier.weight(1f).fillMaxWidth())
                        AsyncImage(model = covers[2], contentDescription = null, modifier = Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(model = covers[0], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = covers[1], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AsyncImage(model = covers[2], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = covers[3], contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun SongList(
    songs: List<Song>,
    onSongClick: (Song) -> Unit,
    emptyText: String,
    modifier: Modifier = Modifier
) {
    if (songs.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
            modifier = modifier.padding(horizontal = adaptiveHorizontalPadding()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(songs) { song ->
                SongListItem(
                    song = song,
                    onClick = { onSongClick(song) }
                )
            }
        }
    }
}

@Composable
private fun SongListItem(
    song: Song,
    onClick: () -> Unit,
    trailingContent: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.coverUrl,
            contentDescription = song.title,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artistName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        trailingContent?.invoke()
    }
}

@Composable
private fun FeedContent(
    recentlyPlayed: List<Song>,
    onSongClick: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    if (recentlyPlayed.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "Play some music to see your activity",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
            modifier = modifier.padding(horizontal = adaptiveHorizontalPadding()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Text(
                    text = "Recently Played",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
            items(recentlyPlayed) { song ->
                SongListItem(
                    song = song,
                    onClick = { onSongClick(song) }
                )
            }
        }
    }
}

@Composable
private fun DownloadsPlaceholder(
    downloadedSongs: List<Song>,
    onPlaySong: (Song) -> Unit,
    onDeleteDownload: (Song) -> Unit
) {
    var songToDelete by remember { mutableStateOf<Song?>(null) }

    if (downloadedSongs.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Downloads",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Downloaded songs will appear here",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else {
        LazyVerticalGrid(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
            columns = GridCells.Adaptive(minSize = adaptiveListMinSize()),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = adaptiveHorizontalPadding(), vertical = WatermelonSpacing.md),
            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            gridItems(
                items = downloadedSongs
            ) { song ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPlaySong(song) },
                    shape = RoundedCornerShape(12.dp),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(WatermelonSpacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!song.coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = song.coverUrl,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(WatermelonSpacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!song.artistName.isNullOrBlank() && song.artistName != "Unknown Artist") {
                                Text(
                                    text = song.artistName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { songToDelete = song },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (songToDelete != null) {
        AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shape = com.watermelon.core.designsystem.component.WatermelonDialogShape, 
            onDismissRequest = { songToDelete = null },
            title = { Text("Delete Download") },
            text = { Text("Remove \"${songToDelete?.title}\" from downloads? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        songToDelete?.let { s ->
                            onDeleteDownload(s)
                        }
                        songToDelete = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { songToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun generateQrBitmap(content: String, size: Int = 512): android.graphics.Bitmap? {
    return try {
        val writer = com.google.zxing.qrcode.QRCodeWriter()
        val bitMatrix = writer.encode(content, com.google.zxing.BarcodeFormat.QR_CODE, size, size)
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bitmap.setPixel(x, y, if (bitMatrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        bitmap
    } catch (e: Exception) {
        null
    }
}
@Composable
fun LibraryAdCard(adUnitId: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var nativeAdState by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.google.android.gms.ads.nativead.NativeAd?>(null) }
    var adFailed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(adUnitId) {
        if (adFailed) return@LaunchedEffect
        val adOptions = com.google.android.gms.ads.nativead.NativeAdOptions.Builder().build()
        val adLoader = com.google.android.gms.ads.AdLoader.Builder(context, adUnitId)
            .forNativeAd { nativeAd ->
                nativeAdState = nativeAd
            }
            .withAdListener(object : com.google.android.gms.ads.AdListener() {
                override fun onAdFailedToLoad(error: com.google.android.gms.ads.LoadAdError) {
                    adFailed = true
                }
            })
            .withNativeAdOptions(adOptions)
            .build()
        adLoader.loadAd(com.google.android.gms.ads.AdRequest.Builder().build())
    }

    androidx.compose.runtime.DisposableEffect(nativeAdState) {
        onDispose {
            nativeAdState?.destroy()
        }
    }

    if (nativeAdState != null) {
        Card(
            modifier = Modifier.fillMaxWidth().height(80.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1C)),
            elevation = CardDefaults.cardElevation(3.dp)
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    val nativeAdView = android.view.LayoutInflater.from(ctx).inflate(
                        ctx.resources.getIdentifier("native_ad_playlist_shape", "layout", ctx.packageName),
                        null
                    ) as com.google.android.gms.ads.nativead.NativeAdView
                    
                    nativeAdView.headlineView = nativeAdView.findViewById(ctx.resources.getIdentifier("ad_headline", "id", ctx.packageName))
                    nativeAdView.advertiserView = nativeAdView.findViewById(ctx.resources.getIdentifier("ad_advertiser", "id", ctx.packageName))
                    nativeAdView.iconView = nativeAdView.findViewById(ctx.resources.getIdentifier("ad_app_icon", "id", ctx.packageName))
                    
                    (nativeAdView.headlineView as android.widget.TextView).text = nativeAdState!!.headline
                    if (nativeAdState!!.advertiser == null) {
                        nativeAdView.advertiserView?.visibility = android.view.View.INVISIBLE
                    } else {
                        nativeAdView.advertiserView?.visibility = android.view.View.VISIBLE
                        (nativeAdView.advertiserView as android.widget.TextView).text = nativeAdState!!.advertiser
                    }
                    
                    if (nativeAdState!!.icon == null) {
                        nativeAdView.iconView?.visibility = android.view.View.INVISIBLE
                    } else {
                        (nativeAdView.iconView as android.widget.ImageView).setImageDrawable(nativeAdState!!.icon?.drawable)
                        nativeAdView.iconView?.visibility = android.view.View.VISIBLE
                    }
                    nativeAdView.setNativeAd(nativeAdState!!)
                    nativeAdView
                },
                modifier = Modifier.fillMaxWidth().height(64.dp)
            )
        }
    }
}

/** Types a file manager may report for .m3u / .m3u8 / .pls files. */
private val PLAYLIST_FILE_TYPES = arrayOf(
    "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl",
    "audio/x-scpls", "text/plain", "application/octet-stream"
)


/** The Blend tab: requests (to you and from you), a way to start one, and your Blends. */
@Composable
private fun BlendTab(
    blends: List<Playlist>,
    incoming: List<com.watermelon.domain.model.FriendRequest>,
    outgoing: List<com.watermelon.domain.model.FriendRequest>,
    isPremium: Boolean,
    onStartBlend: () -> Unit,
    onRespond: (com.watermelon.domain.model.FriendRequest, Boolean) -> Unit,
    onCancel: (com.watermelon.domain.model.FriendRequest) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onPlayPlaylist: (Playlist) -> Unit,
    onShufflePlaylist: (Playlist) -> Unit,
    onSharePlaylist: (Playlist) -> Unit,
    onEditPlaylist: (Playlist) -> Unit,
    onShowQr: (Playlist) -> Unit,
    onDeletePlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = adaptiveHorizontalPadding())) {
        // Start a Blend
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), MaterialTheme.colorScheme.surfaceVariant)
                    )
                )
                .clickable(onClickLabel = "Start a Blend", onClick = onStartBlend)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.Shuffle, null, tint = MaterialTheme.colorScheme.onPrimary) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Blend with a friend", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                Text(
                    "Send a request by username or share your link. One playlist from both your tastes, refreshed weekly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }

        incoming.forEach { r ->
            val blend = r.kind == com.watermelon.domain.model.FriendRequest.Kind.BLEND
            BlendRequestRow(
                title = if (blend) "${r.otherName} wants to Blend" else "${r.otherName} invited you to collaborate",
                subtitle = if (blend) "Accept to make a Blend together" else "On \"${r.playlistName ?: "a playlist"}\"",
                primary = "Accept" to { onRespond(r, true) },
                secondary = "Decline" to { onRespond(r, false) }
            )
        }
        outgoing.forEach { r ->
            BlendRequestRow(
                title = "Waiting for ${r.otherName}",
                subtitle = "Your Blend appears here when they accept",
                primary = null,
                secondary = "Cancel" to { onCancel(r) }
            )
        }

        Text(
            "Your Blends",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)
        )
        if (blends.isEmpty()) {
            Text(
                "No Blends yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        } else {
            PlaylistList(
                playlists = blends,
                isPremium = isPremium,
                onPlaylistClick = onPlaylistClick,
                onPlayPlaylist = onPlayPlaylist,
                onShufflePlaylist = onShufflePlaylist,
                onSharePlaylist = onSharePlaylist,
                onEditPlaylist = onEditPlaylist,
                onShowQr = onShowQr,
                onDeletePlaylist = onDeletePlaylist,
                onCreatePlaylist = onCreatePlaylist,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun BlendRequestRow(
    title: String,
    subtitle: String,
    primary: Pair<String, () -> Unit>?,
    secondary: Pair<String, () -> Unit>
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = secondary.second) { Text(secondary.first, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (primary != null) {
            Button(
                onClick = primary.second,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) { Text(primary.first) }
        }
    }
}

private fun deleteTitle(p: Playlist): String = when {
    p.isSharedWithMe -> "Leave \"${p.name}\"?"
    p.source == com.watermelon.domain.model.PlaylistSource.BLEND -> "Delete this Blend?"
    p.isCollaborative -> "Delete shared playlist?"
    else -> "Delete playlist?"
}

/** Says exactly who loses what, and who gets told. */
private fun deleteWarning(p: Playlist): String = when {
    p.isSharedWithMe ->
        "You'll lose access and can't add or remove songs any more. The owner and the other collaborators will get a notification."
    p.source == com.watermelon.domain.model.PlaylistSource.BLEND -> {
        val friend = p.description?.removePrefix("Blend with ")?.takeIf { it.isNotBlank() && it != p.description } ?: "your friend"
        "This deletes the Blend for you and $friend. $friend will get a notification. You can start a new Blend later."
    }
    p.isCollaborative ->
        "\"${p.name}\" will be deleted for everyone you invited, and they'll get a notification. This can't be undone."
    else -> "Delete \"${p.name}\"? This can't be undone."
}
