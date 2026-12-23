@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.watermelon.feature.home

import com.watermelon.core.designsystem.component.WatermelonSectionHeader
import com.watermelon.core.designsystem.component.pressable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest

import com.watermelon.core.designsystem.layout.adaptiveBigCardWidth
import com.watermelon.core.designsystem.layout.adaptiveHorizontalPadding
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.layout.adaptiveSmallCardWidth
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.feature.player.PlayerViewModel
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.CommunityPlaylist
import com.watermelon.domain.model.Artist
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class MusicNews(
    val imageUrl: String,
    val title: String,
    val source: String,
    val timeAgo: String,
    val url: String = ""
)

@Composable
fun HomeScreen(
    onSearchClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onProfileClick: () -> Unit = {},
    onSongClick: (Song, List<Song>) -> Unit = { _, _ -> },
    /** Continue Listening: like [onSongClick] but resumes where the song was left. */
    onContinueListening: (Song, List<Song>) -> Unit = onSongClick,
    onPlayerClick: () -> Unit = {},
    onArtistClick: (Artist) -> Unit = {},
    onPlaylistClick: (com.watermelon.domain.model.CommunityPlaylist) -> Unit = {},
    onRadioPlay: (com.watermelon.domain.model.RadioStation) -> Unit = {},
    playerViewModel: PlayerViewModel,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val showSheet by viewModel.showAddToPlaylistSheet.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snackbarHostState = remember { SnackbarHostState() }
    val toastMessage by viewModel.addToPlaylistMessage.collectAsStateWithLifecycle()
    val youtubeSongs by viewModel.youtubeSongsToPlay.collectAsStateWithLifecycle()

    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearAddToPlaylistMessage()
        }
    }

    LaunchedEffect(youtubeSongs) {
        youtubeSongs?.let { songs ->
            if (songs.isNotEmpty()) {
                playerViewModel.playQueue(songs, 0)
                onPlayerClick()
            }
            viewModel.clearYoutubeSongsToPlay()
        }
    }

    val user by viewModel.user.collectAsStateWithLifecycle()
    HomeScreenContent(
        uiState = uiState,
        user = user,
        onSearchClick = onSearchClick,
        onSettingsClick = onSettingsClick,
        onProfileClick = onProfileClick,
        onSongClick = onSongClick,
        onContinueListening = onContinueListening,
        onPlayerClick = onPlayerClick,
        onAddToPlaylist = viewModel::onAddToPlaylistClick,
        onSaveCommunityPlaylist = viewModel::saveCommunityPlaylist,
        snackbarHostState = snackbarHostState,
        onArtistClick = onArtistClick,
        onPlaylistClick = onPlaylistClick
    )

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = viewModel::onDismissAddToPlaylist,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    text = "Add to Playlist",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(vertical = 16.dp, horizontal = 24.dp)
                )
                playlists.forEach { playlist ->
                    ListItem(
                        headlineContent = { Text(playlist.name) },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                        modifier = Modifier.clickable {
                            viewModel.onPlaylistSelected(playlist.id)
                        }
                    )
                }
                var naming by remember { mutableStateOf(false) }
                var newName by remember { mutableStateOf("") }
                if (!naming) {
                    ListItem(
                        headlineContent = { Text("Create New Playlist", color = WatermelonRed) },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = WatermelonRed) },
                        modifier = Modifier.clickable { naming = true }
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it.take(60) },
                            label = { Text("Playlist name") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { viewModel.createPlaylistWithSelectedSong(newName) },
                            enabled = newName.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.height(56.dp)
                        ) { Text("Create", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

}

@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    user: com.watermelon.domain.model.User? = null,
    onSearchClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onProfileClick: () -> Unit = {},
    onSongClick: (Song, List<Song>) -> Unit,
    onContinueListening: (Song, List<Song>) -> Unit = onSongClick,
    onPlayerClick: () -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onSaveCommunityPlaylist: (com.watermelon.domain.model.CommunityPlaylist) -> Unit = {},
    onPlaylistClick: (com.watermelon.domain.model.CommunityPlaylist) -> Unit = {},
    onRadioPlay: (com.watermelon.domain.model.RadioStation) -> Unit = {},
    snackbarHostState: SnackbarHostState,
    onArtistClick: (Artist) -> Unit = {}
) {
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val cardWidth = maxOf(152.dp, (screenWidth - 48.dp) / 2.3f)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Watermelon",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            color = WatermelonRed,
                            letterSpacing = 2.sp
                        )
                    )
                },
                actions = {
                    if (user != null) InboxBell(snackbarHostState)
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    if (user != null) {
                        // 48dp touch target around the 36dp avatar; the holiday hat sits outside the clip.
                        Box(Modifier.padding(end = 4.dp).size(48.dp)) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(onClickLabel = "Open profile", onClick = onProfileClick),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current)
                                    .data(user.avatarUrl ?: "")
                                    .crossfade(true)
                                    .build(),
                                contentDescription = "Profile",
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                        }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.95f)
                )
            )
        }
    ) { padding ->
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // ── HERO CAROUSEL ──
            if (uiState.trendingMusic.isNotEmpty()) {
                item(key = "hero") {
                    HeroCarousel(
                        songs = uiState.trendingMusic.take(5),
                        onSongClick = { song -> onSongClick(song, uiState.trendingMusic) }
                    )
                }
            }

            // ── CONTINUE LISTENING ──
            if (uiState.recentlyPlayed.isNotEmpty()) {
                item(key = "continue") {
                    SectionHeader(title = "Continue Listening")
                    SongHorizontalRow(
                        songs = uiState.recentlyPlayed,
                        onSongClick = onContinueListening
                    )
                }
            }

            // ── MADE FOR YOU (built on-device from yesterday's listening) ──
            uiState.dailyMix?.takeIf { it.songs.isNotEmpty() }?.let { mix ->
                item(key = "daily_mix") {
                    WatermelonSectionHeader(
                        title = "Made for You",
                        subtitle = buildString {
                            append("From ${mix.playsAnalyzed} plays yesterday")
                            if (mix.topArtists.isNotEmpty()) {
                                append(" · ")
                                append(mix.topArtists.joinToString())
                            }
                        }
                    )
                    SongHorizontalRow(songs = mix.songs, onSongClick = onSongClick)
                }
            }

            // ── YOUR FAVOURITE ARTISTS (built on the phone, daily) ──
            if (uiState.favouriteArtists.size >= 2) {
                item(key = "fav_artists") {
                    Column(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                        WatermelonSectionHeader(title = "Your favourite artists")
                        FavouriteArtistsRow(uiState.favouriteArtists) { a ->
                            onArtistClick(Artist(id = a.id, name = a.name, bio = null, imageUrl = a.imageUrl))
                        }
                    }
                }
            }

            // ── MORE LIKE <ARTIST> #1 (near the top) ──
            uiState.moreLikes.getOrNull(0)?.takeIf { it.mixes.isNotEmpty() }?.let { more ->
                item(key = "more_like_0") {
                    MoreLikeSection(more, onArtistClick = { a ->
                        onArtistClick(Artist(id = a.id, name = a.name, bio = null, imageUrl = a.imageUrl))
                    }, onPlay = { songs -> songs.firstOrNull()?.let { onSongClick(it, songs) } })
                }
            }

            // ── TOP HITS ──
            if (uiState.trendingMusic.isNotEmpty()) {
                item(key = "top_hits") {
                    SectionHeader(title = "Top Hits")
                    SongHorizontalRow(songs = uiState.trendingMusic.take(8), onSongClick = onSongClick)
                }
            }

            // ── FEATURED ARTISTS ──
            if (uiState.trendingArtists.isNotEmpty()) {
                item(key = "artists") {
                    SectionHeader(title = "Featured Artists")
                    FeaturedArtistsRow(
                        artists = uiState.trendingArtists.take(6),
                        onArtistClick = onArtistClick
                    )
                }
            }

            // ── GENRE SECTIONS ──
            // ── MORE LIKE <ARTIST> #2 (further down, a different artist) ──
            uiState.moreLikes.getOrNull(1)?.takeIf { it.mixes.isNotEmpty() }?.let { more ->
                item(key = "more_like_1") {
                    MoreLikeSection(more, onArtistClick = { a ->
                        onArtistClick(Artist(id = a.id, name = a.name, bio = null, imageUrl = a.imageUrl))
                    }, onPlay = { songs -> songs.firstOrNull()?.let { onSongClick(it, songs) } })
                }
            }

            genreSections(uiState, onSongClick)

            item(key = "bottom_space") { Spacer(modifier = Modifier.height(WatermelonSpacing.lg)) }
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  HERO CAROUSEL
// ═══════════════════════════════════════════════════════════
@Composable
private fun HeroCarousel(songs: List<Song>, onSongClick: (Song) -> Unit) {
    val pagerState = rememberPagerState(pageCount = { songs.size })
    // Auto-advance every 4s, but never while the user is dragging the carousel.
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    // Keyed on settledPage (not currentPage): currentPage flips halfway through the slide,
    // which used to restart this effect and cancel the animation mid-way — the "glitch".
    LaunchedEffect(pagerState.settledPage, isDragged) {
        if (isDragged || songs.size < 2) return@LaunchedEffect
        delay(4000)
        if (!pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(
                page = (pagerState.settledPage + 1) % songs.size,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 600, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            )
        }
    }

    Column {
        HorizontalPager(
            state = pagerState,
            beyondBoundsPageCount = 1,
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(24.dp))
        ) { page ->
            val song = songs[page]
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pressable(onClickLabel = "Play ${song.title}") { onSongClick(song) }
            ) {
                AsyncImage(
                    model = song.coverUrl,
                    contentDescription = song.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)),
                                startY = 60f
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(20.dp)
                ) {
                    Text(
                        text = if (page == 0) "Trending Worldwide" else "Tonight\'s Top Pick",
                        style = MaterialTheme.typography.labelSmall,
                        color = WatermelonRed,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artistName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
                FloatingActionButton(
                    onClick = { onSongClick(song) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(20.dp)
                        .size(48.dp),
                    containerColor = WatermelonRed,
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.White)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        // Page indicator dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            repeat(songs.size) { index ->
                val color = if (index == pagerState.currentPage) WatermelonRed else Color.White.copy(alpha = 0.3f)
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(if (index == pagerState.currentPage) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

// ═══════════════════════════════════════════════════════════
//  ARTIST CIRCLES (BIG)
// ═══════════════════════════════════════════════════════════
@Composable
private fun TrendingArtistsRow(
    artists: List<Artist>,
    onArtistClick: (Artist) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        items(artists, key = { it.id }) { artist ->
            ArtistCircleItem(
                artist = artist,
                onClick = { onArtistClick(artist) }
            )
        }
    }
}

@Composable
private fun ArtistCircleItem(
    artist: Artist,
    onClick: () -> Unit
) {
    val circleSize = 130.dp
    Column(
        modifier = Modifier
            .width(circleSize)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(circleSize),
            contentAlignment = Alignment.Center
        ) {
            // Glowing border
            Box(
                modifier = Modifier
                    .size(circleSize)
                    .clip(CircleShape)
                    .background(
                        Brush.sweepGradient(
                            listOf(WatermelonRed, Color(0xFF00BFFF), WatermelonRed)
                        )
                    )
            )
            AsyncImage(
                model = artist.imageUrl?.takeIf { it.isNotBlank() }
                    ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                contentDescription = artist.name,
                modifier = Modifier
                    .size(circleSize - 6.dp)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
            if (artist.verified) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Verified",
                    tint = Color(0xFF00BFFF),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                        .padding(2.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (artist.subscriberCount > 0) {
            val subs = when {
                artist.subscriberCount >= 1_000_000 -> "%.1fM".format(artist.subscriberCount / 1_000_000.0)
                artist.subscriberCount >= 1_000 -> "%.1fK".format(artist.subscriberCount / 1_000.0)
                else -> "${artist.subscriberCount}"
            }
            Text(
                text = "$subs followers",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  PLAYLIST BOX CARD
// ═══════════════════════════════════════════════════════════
@Composable
private fun PlaylistBoxCard(
    playlist: CommunityPlaylist,
    cardWidth: androidx.compose.ui.unit.Dp,
    onPlaylistClick: () -> Unit = {},
    onSaveClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier.width(cardWidth),
        horizontalAlignment = Alignment.Start
    ) {
        Card(
            modifier = Modifier
                .size(cardWidth)
                .clickable(onClick = onPlaylistClick),
            shape = RoundedCornerShape(20.dp),
            elevation = CardDefaults.cardElevation(4.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = playlist.coverUrl?.takeIf { it.isNotBlank() }
                        ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                    contentDescription = playlist.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)),
                                startY = 80f
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    contentAlignment = Alignment.TopEnd
                ) {
                    IconButton(
                        onClick = onSaveClick,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = "Save",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp)
                ) {
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(WatermelonSpacing.sm))
        Text(
            text = playlist.name,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (playlist.creatorDisplayName.isNotBlank()) {
            Text(
                text = "by ${playlist.creatorDisplayName}",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  MOOD ROW
// ═══════════════════════════════════════════════════════════
private data class MoodItem(val emoji: String, val label: String, val gradient: List<Color>)

@Composable
private fun LiveRadioRow(
    stations: List<com.watermelon.domain.model.RadioStation>,
    onPlay: (com.watermelon.domain.model.RadioStation) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(stations, key = { it.stationuuid ?: it.name ?: "" }) { station ->
            Card(
                modifier = Modifier
                    .width(140.dp)
                    .height(180.dp)
                    .clickable { onPlay(station) },
                shape = RoundedCornerShape(20.dp),
                elevation = CardDefaults.cardElevation(4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = station.favicon?.takeIf { it.isNotBlank() }
                            ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                        contentDescription = station.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)),
                                    startY = 60f
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = station.name ?: "",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${station.country} • LIVE",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF4CAF50)
                        )
                    }
                    IconButton(
                        onClick = { onPlay(station) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(32.dp)
                            .background(Color.White.copy(alpha = 0.2f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsBroadcastRow(
    news: List<com.watermelon.feature.home.MusicNews>,
    onNewsClick: (com.watermelon.feature.home.MusicNews) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(news) { item ->
            Card(
                modifier = Modifier
                    .width(280.dp)
                    .height(120.dp)
                    .clickable { onNewsClick(item) },
                shape = RoundedCornerShape(16.dp),
                elevation = CardDefaults.cardElevation(4.dp)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = item.imageUrl,
                        contentDescription = item.title,
                        modifier = Modifier
                            .width(120.dp)
                            .fillMaxHeight(),
                        contentScale = ContentScale.Crop
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.source,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = item.timeAgo,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturedArtistsRow(
    artists: List<Artist>,
    onArtistClick: (Artist) -> Unit
) {
    // No auto-scroll: a row that moves by itself every 2.5s is distracting and fights the user.
    val listState = rememberLazyListState()
    val cardWidth = (LocalConfiguration.current.screenWidthDp.dp - 48.dp).coerceIn(260.dp, 340.dp)
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(artists, key = { it.id }) { artist ->
            Card(
                modifier = Modifier
                    .width(cardWidth)
                    .height(170.dp)
                    .pressable(onClickLabel = "Open ${artist.name}") { onArtistClick(artist) },
                shape = RoundedCornerShape(20.dp),
                elevation = CardDefaults.cardElevation(0.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = artist.imageUrl?.takeIf { it.isNotBlank() }
                            ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                        contentDescription = artist.name,
                        modifier = Modifier
                            .width(170.dp)
                            .fillMaxHeight(),
                        contentScale = ContentScale.Crop
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            artist.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (artist.subscriberCount > 0) {
                            val subs = when {
                                artist.subscriberCount >= 1_000_000 -> "%.1fM".format(artist.subscriberCount / 1_000_000.0)
                                artist.subscriberCount >= 1_000 -> "%.1fK".format(artist.subscriberCount / 1_000.0)
                                else -> "${artist.subscriberCount}"
                            }
                            Text(
                                "$subs followers",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        artist.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                bio,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  SECTIONS
// ═══════════════════════════════════════════════════════════
fun LazyListScope.genreSections(uiState: HomeUiState, onSongClick: (Song, List<Song>) -> Unit) {
    // The language chosen in Settings comes first (English by default).
    if (uiState.languageRow.isNotEmpty()) {
        item(key = "genre_language_${uiState.language.name}") {
            SectionHeader(title = "Top in ${uiState.language.label}")
            SongHorizontalRow(songs = uiState.languageRow, onSongClick = onSongClick)
        }
    }
    val bollywoodRow: LazyListScope.() -> Unit = {
        if (uiState.bollywood.isNotEmpty()) {
            item(key = "genre_bollywood") {
                SectionHeader(title = "Bollywood")
                SongHorizontalRow(songs = uiState.bollywood, onSongClick = onSongClick)
            }
        }
    }
    val englishRow: LazyListScope.() -> Unit = {
        if (uiState.hollywood.isNotEmpty()) {
            item(key = "genre_hollywood") {
                SectionHeader(title = "English hits")
                SongHorizontalRow(songs = uiState.hollywood, onSongClick = onSongClick)
            }
        }
    }
    if (uiState.language == com.watermelon.domain.model.ContentLanguage.HINDI) { bollywoodRow(); englishRow() }
    else { englishRow(); bollywoodRow() }
    
    item {
        HomeNativeVideoAd(isPremium = uiState.isPremium, adUnitId = uiState.adUnitId)
    }

    if (uiState.pop.isNotEmpty()) {
        item(key = "genre_pop") {
            SectionHeader(title = "Pop")
            SongHorizontalRow(songs = uiState.pop, onSongClick = onSongClick)
        }
    }
    if (uiState.rock.isNotEmpty()) {
        item(key = "genre_rock") {
            SectionHeader(title = "Rock")
            SongHorizontalRow(songs = uiState.rock, onSongClick = onSongClick)
        }
    }

    item {
        HomeStandardBanner(isPremium = uiState.isPremium, adUnitId = uiState.adUnitId)
    }

    if (uiState.jazz.isNotEmpty()) {
        item(key = "genre_jazz") {
            SectionHeader(title = "Jazz")
            SongHorizontalRow(songs = uiState.jazz, onSongClick = onSongClick)
        }
    }
    if (uiState.classical.isNotEmpty()) {
        item(key = "genre_classical") {
            SectionHeader(title = "Classical")
            SongHorizontalRow(songs = uiState.classical, onSongClick = onSongClick)
        }
    }

    item {
        HomeNativeVideoAd(isPremium = uiState.isPremium, adUnitId = uiState.adUnitId)
    }

    if (uiState.hiphop.isNotEmpty()) {
        item(key = "genre_hip_hop") {
            SectionHeader(title = "Hip Hop")
            SongHorizontalRow(songs = uiState.hiphop, onSongClick = onSongClick)
        }
    }
    if (uiState.electronic.isNotEmpty()) {
        item(key = "genre_electronic") {
            SectionHeader(title = "Electronic")
            SongHorizontalRow(songs = uiState.electronic, onSongClick = onSongClick)
        }
    }
}


@Composable
private fun SectionHeader(title: String) = WatermelonSectionHeader(title = title)

@Composable
private fun SongHorizontalRow(
    songs: List<Song>,
    onSongClick: (Song, List<Song>) -> Unit
) {
    val cardWidth = adaptiveBigCardWidth()
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
    ) {
        items(songs, key = { it.id }, contentType = { "song_card" }) { song ->
            Column(
                modifier = Modifier
                    .width(cardWidth)
                    .pressable(onClickLabel = "Play ${song.title}") { onSongClick(song, songs) },
                horizontalAlignment = Alignment.Start
            ) {
                // Artwork only: the title sits below instead of twice over the image.
                AsyncImage(
                    model = song.coverUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .size(cardWidth)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentScale = ContentScale.Crop
                )
                Spacer(modifier = Modifier.height(WatermelonSpacing.sm))
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = song.artistName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}


@Composable
private fun FavouriteArtistsRow(
    artists: List<com.watermelon.data.listening.TasteArtist>,
    onClick: (com.watermelon.data.listening.TasteArtist) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(artists, key = { it.id }) { a ->
            Column(
                Modifier.width(140.dp).pressable(onClickLabel = "Open ${a.name}") { onClick(a) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(140.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Text(a.name.take(1).uppercase(), style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!a.imageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = coil.request.ImageRequest.Builder(LocalContext.current).data(a.imageUrl).crossfade(250).build(),
                            contentDescription = a.name, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    a.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun MoreLikeSection(
    more: com.watermelon.data.listening.MoreLike,
    onArtistClick: (com.watermelon.data.listening.TasteArtist) -> Unit,
    onPlay: (List<Song>) -> Unit
) {
    Column(Modifier.padding(top = 24.dp, bottom = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().pressable(onClickLabel = "Open ${more.artist.name}") { onArtistClick(more.artist) }
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (!more.artist.imageUrl.isNullOrBlank()) {
                    AsyncImage(model = more.artist.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                }
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("More like", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(more.artist.name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(more.mixes, key = { it.kind + it.title }) { mix ->
                Column(Modifier.width(170.dp).pressable(onClickLabel = "Play ${mix.title}") { onPlay(mix.songs) }) {
                    MixArt(mix)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (mix.kind == "radio") "Radio · ${mix.songs.size} songs" else "Mix · ${mix.songs.size} songs",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(mix.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Square mix art in Watermelon colours: overlapping artist photos for Radio, a photo with a title band otherwise. */
@Composable
private fun MixArt(mix: com.watermelon.data.listening.TasteMix) {
    val palettes = listOf(
        listOf(Color(0xFFFF4F6D), Color(0xFFB3123A)),
        listOf(Color(0xFF2FBF71), Color(0xFF0E5A34)),
        listOf(Color(0xFFFFB547), Color(0xFFE0592A)),
        listOf(Color(0xFF7C7CFF), Color(0xFF2B2D7A))
    )
    val bg = palettes[(mix.title.hashCode() and 0x7fffffff) % palettes.size]
    Box(
        Modifier.size(170.dp).clip(RoundedCornerShape(14.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(bg))
    ) {
        if (mix.kind == "radio" && mix.images.isNotEmpty()) {
            // Up to three round photos, the main artist in the middle and larger.
            val imgs = mix.images
            imgs.getOrNull(1)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp, bottom = 18.dp).size(64.dp).clip(CircleShape)) }
            imgs.getOrNull(2)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp, bottom = 18.dp).size(64.dp).clip(CircleShape)) }
            AsyncImage(imgs[0], null, contentScale = ContentScale.Crop,
                modifier = Modifier.align(Alignment.Center).padding(bottom = 18.dp).size(92.dp).clip(CircleShape)
                    .background(Color.White).padding(3.dp).clip(CircleShape))
            Text("RADIO", color = Color.White, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Black, letterSpacing = 2.sp),
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
        } else {
            val img = mix.images.firstOrNull() ?: mix.songs.firstOrNull()?.coverUrl
            if (!img.isNullOrBlank()) AsyncImage(img, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, bg[1].copy(alpha = 0.92f)))))
        }
        Text(
            mix.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
        )
    }
}
