package com.watermelon.feature.search

import com.watermelon.core.designsystem.component.WatermelonEmptyState
import com.watermelon.core.designsystem.component.pressable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.SuggestionChip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.core.designsystem.animation.ShimmerCard
import com.watermelon.core.designsystem.layout.adaptiveHorizontalPadding
import com.watermelon.core.designsystem.layout.adaptiveListMinSize
import com.watermelon.core.designsystem.layout.adaptiveMaxContentWidth
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.CommunityPlaylist
import com.watermelon.domain.model.Artist
import androidx.compose.ui.platform.LocalConfiguration

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBackClick: () -> Unit,
    onSongClick: (Song, Int, List<Song>) -> Unit,
    onPlaylistClick: () -> Unit = {},
    onArtistClick: (Artist) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel()
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val showSheet by viewModel.showAddToPlaylistSheet.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val toastMessage by viewModel.addToPlaylistMessage.collectAsStateWithLifecycle()
    val artistResults by viewModel.artistResults.collectAsStateWithLifecycle()
    val isPremium by viewModel.isPremium.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val playPlaylistEvent by viewModel.playPlaylistEvent.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(playPlaylistEvent) {
        playPlaylistEvent?.let { songs ->
            if (songs.isNotEmpty()) {
                onSongClick(songs.first(), 0, songs)
            }
            viewModel.clearPlayPlaylistEvent()
        }
    }

    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearAddToPlaylistMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Search") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        SearchScreenContent(
            query = query,
            results = results,
            isLoading = isLoading,
            padding = padding,
            onQueryChange = viewModel::onQueryChange,
            onSongClick = onSongClick,
            onAddToPlaylist = viewModel::onAddToPlaylistClick,
            onSavePlaylist = viewModel::onSavePlaylist,
            onPlaylistClick = viewModel::onPlaylistClick,
            playlistResults = viewModel.playlistResults.collectAsStateWithLifecycle().value,
            selectedCategory = viewModel.selectedCategory.collectAsStateWithLifecycle().value,
            onCategorySelected = viewModel::onCategorySelected,
            artistResults = artistResults,
            onArtistClick = onArtistClick,
            isPremium = isPremium
        )
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = viewModel::onDismissAddToPlaylist,
            sheetState = sheetState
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
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SearchScreenContent(
    query: String,
    results: List<Song>,
    isLoading: Boolean,
    padding: PaddingValues,
    onQueryChange: (String) -> Unit,
    onSongClick: (Song, Int, List<Song>) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onSavePlaylist: (CommunityPlaylist) -> Unit = {},
    onPlaylistClick: (CommunityPlaylist) -> Unit = {},
    playlistResults: List<CommunityPlaylist> = emptyList(),
    selectedCategory: SearchCategory = SearchCategory.SONGS,
    onCategorySelected: (SearchCategory) -> Unit = {},
    artistResults: List<Artist> = emptyList(),
    onArtistClick: (Artist) -> Unit = {},
    isPremium: Boolean = false
) {
    val maxWidth = adaptiveMaxContentWidth()
    val widthModifier = if (maxWidth == androidx.compose.ui.unit.Dp.Unspecified)
        Modifier.fillMaxWidth()
    else
        Modifier.widthIn(max = maxWidth).fillMaxWidth()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = widthModifier
            .fillMaxHeight()
            .padding(horizontal = adaptiveHorizontalPadding())
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search songs, artists...") },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = WatermelonRed
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            shape = RoundedCornerShape(50),
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = WatermelonRed,
                focusedLeadingIconColor = WatermelonRed,
                unfocusedBorderColor = Color.Transparent,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        )

        Spacer(modifier = Modifier.height(WatermelonSpacing.md))

        // Category Filter Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
        ) {
            FilterChip(
                selected = selectedCategory == SearchCategory.SONGS,
                onClick = { onCategorySelected(SearchCategory.SONGS) },
                label = { Text("Songs") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = WatermelonRed,
                    selectedLabelColor = Color.White
                )
            )
            FilterChip(
                selected = selectedCategory == SearchCategory.ARTISTS,
                onClick = { onCategorySelected(SearchCategory.ARTISTS) },
                label = { Text("Artists") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = WatermelonRed,
                    selectedLabelColor = Color.White
                )
            )
        }

        Spacer(modifier = Modifier.height(WatermelonSpacing.md))

        if (isLoading) {
            Column(verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)) {
                repeat(6) {
                    ShimmerCard(height = 72.dp)
                }
            }
        } else if (query.isBlank()) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "Try searching for",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(vertical = WatermelonSpacing.sm)
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
                ) {
                    searchSuggestions.forEach { suggestion ->
                        SuggestionChip(
                            onClick = { onQueryChange(suggestion) },
                            label = { Text(suggestion) },
                            icon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                }
            }
        } else if (selectedCategory == SearchCategory.ARTISTS) {
            if (artistResults.isNotEmpty()) {
                LazyVerticalGrid(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
                    columns = GridCells.Fixed(2),
                    verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
                ) {
                    items(artistResults) { artist ->
                        ArtistResultItem(
                            artist = artist,
                            onClick = { onArtistClick(artist) }
                        )
                    }
                }
            } else {
                WatermelonEmptyState(
                    icon = Icons.Default.SearchOff,
                    title = "No artists found",
                    message = "Check the spelling or try a different name."
                )
            }
        } else {
            if (results.isNotEmpty()) {
                LazyVerticalGrid(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = com.watermelon.core.designsystem.layout.LocalMiniPlayerInset.current),
                    columns = GridCells.Adaptive(minSize = adaptiveListMinSize()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
                ) {
                    val countBeforeAd = 3
                    val hasAd = results.size > countBeforeAd && !isPremium

                    itemsIndexed(results.take(countBeforeAd)) { index, song ->
                        SearchResultItem(
                            song = song,
                            onClick = { onSongClick(song, index, results) },
                            onAddToPlaylist = { onAddToPlaylist(song) }
                        )
                    }

                    if (hasAd) {
                        item {
                            SearchAdItem(
                                isPremium = isPremium,
                                adUnitId = "ca-app-pub-2012618948788123/8054753408"
                            )
                        }
                    }

                    itemsIndexed(results.drop(countBeforeAd)) { index, song ->
                        val adjustedIndex = index + countBeforeAd
                        SearchResultItem(
                            song = song,
                            onClick = { onSongClick(song, adjustedIndex, results) },
                            onAddToPlaylist = { onAddToPlaylist(song) }
                        )
                    }
                }
            } else {
                WatermelonEmptyState(
                    icon = Icons.Default.SearchOff,
                    title = "No songs found",
                    message = "Try another song, artist or a few words from the lyrics."
                )
            }
        }
    }
    }
}

private val searchSuggestions = listOf(
    "Arijit Singh", "Lo-fi", "Bollywood hits", "Punjabi", "Taylor Swift", "Karan Aujla", "Workout", "Old songs"
)

@Composable
private fun SearchResultItem(
    song: Song,
    onClick: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    // Flat row (no card background): the artwork carries the colour, the whole row plays.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .pressable(onClickLabel = "Play ${song.title}", onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.coverUrl?.takeIf { it.isNotBlank() }
                ?: com.watermelon.core.designsystem.R.drawable.app_logo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        Spacer(modifier = Modifier.width(WatermelonSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = listOfNotNull(
                    song.artistName.takeIf { it.isNotBlank() },
                    song.durationMs.takeIf { it > 0 }?.let { ms -> "%d:%02d".format(ms / 60000, (ms / 1000) % 60) }
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onAddToPlaylist) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "More options for ${song.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ArtistResultItem(
    artist: Artist,
    onClick: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(artist.id) { visible = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 5 }
    ) {
        Column(
            modifier = Modifier
                .width(maxOf(148.dp, (LocalConfiguration.current.screenWidthDp.dp - 48.dp) / 2.3f))
                .clickable(onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AsyncImage(
                model = artist.imageUrl?.takeIf { it.isNotBlank() }
                    ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                contentDescription = artist.name,
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
            )
            Spacer(modifier = Modifier.height(WatermelonSpacing.sm))
            Text(
                text = artist.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = formatSubscriberCount(artist.subscriberCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CompactArtistItem(
    artist: Artist,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(80.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AsyncImage(
            model = artist.imageUrl?.takeIf { it.isNotBlank() }
                ?: com.watermelon.core.designsystem.R.drawable.app_logo,
            contentDescription = artist.name,
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
        )
        Spacer(modifier = Modifier.height(WatermelonSpacing.xs))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatSubscriberCount(count: Long): String {
    return when {
        count >= 1_000_000 -> String.format("%.1fM subscribers", count / 1_000_000.0)
        count >= 1_000 -> String.format("%.1fK subscribers", count / 1_000.0)
        count > 0 -> "$count subscribers"
        else -> "" // hidden or not known
    }
}

@Composable
private fun PlaylistResultItem(
    playlist: CommunityPlaylist,
    onClick: () -> Unit,
    onSave: () -> Unit = {}
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(playlist.id) { visible = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 5 }
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(2.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(WatermelonSpacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = playlist.coverUrl?.takeIf { it.isNotBlank() }
                        ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                    contentDescription = playlist.name,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Spacer(modifier = Modifier.width(WatermelonSpacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${playlist.songCount} songs",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playlist.creatorDisplayName.isNotBlank()) {
                        Text(
                            text = "by ${playlist.creatorDisplayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledIconButton(
                        onClick = onClick,
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = WatermelonRed,
                            contentColor = androidx.compose.ui.graphics.Color.White
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Open",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    FilledIconButton(
                        onClick = onSave,
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = WatermelonRed,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = "Add to Library",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}
