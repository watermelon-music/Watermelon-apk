@file:OptIn(ExperimentalMaterial3Api::class)

package com.watermelon.app.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import com.watermelon.core.designsystem.animation.ShimmerCard
import com.watermelon.core.designsystem.component.WatermelonEmptyState
import com.watermelon.core.designsystem.component.WatermelonSectionHeader
import com.watermelon.core.designsystem.component.pressable
import com.watermelon.core.designsystem.layout.LocalMiniPlayerInset
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.model.RadioCountry
import com.watermelon.domain.model.RadioStation

@Composable
fun RadioScreen(
    onPlayStation: (RadioStation) -> Unit,
    onOpenRecap: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    viewModel: RadioViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val play: (RadioStation) -> Unit = { station ->
        viewModel.recordRecentlyPlayed(station)
        onPlayStation(station)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Radio, contentDescription = null, tint = WatermelonRed)
                        Spacer(Modifier.width(WatermelonSpacing.sm))
                        Text("Radio", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            RadioSearchField(query = state.searchQuery, onQueryChange = viewModel::onSearchQueryChange)

            if (state.searchQuery.isNotBlank()) {
                SearchResults(state, onPlay = play, onToggleFavorite = viewModel::toggleFavorite)
            } else {
                SectionChips(selected = state.section, onSelect = viewModel::selectSection)

                AnimatedContent(targetState = state.section, label = "radioSection") { section ->
                    when (section) {
                        RadioSection.GLOBAL -> GlobalSection(state, viewModel, play, onOpenRecap, onOpenStats)
                        RadioSection.COUNTRIES -> CountriesSection(state, viewModel, play)
                        RadioSection.FAVORITES -> SavedList(
                            stations = state.favoriteStations,
                            favoriteKeys = state.favoriteKeys,
                            emptyIcon = Icons.Filled.FavoriteBorder,
                            emptyTitle = "No favorite stations yet",
                            emptyMessage = "Tap the heart on any station to keep it here. Favorites sync to your account.",
                            onPlay = play,
                            onToggleFavorite = viewModel::toggleFavorite
                        )
                        RadioSection.RECENT -> SavedList(
                            stations = state.recentStations,
                            favoriteKeys = state.favoriteKeys,
                            emptyIcon = Icons.Filled.History,
                            emptyTitle = "Nothing played yet",
                            emptyMessage = "Stations you listen to will show up here.",
                            onPlay = play,
                            onToggleFavorite = viewModel::toggleFavorite
                        )
                    }
                }
            }
        }
    }
}

// ── Top: search + section chips ────────────────────────────────────────────

@Composable
private fun RadioSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text("Search stations, cities, genres") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = WatermelonRed,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedBorderColor = Color.Transparent
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm)
    )
}

@Composable
private fun SectionChips(selected: RadioSection, onSelect: (RadioSection) -> Unit) {
    val icons = mapOf(
        RadioSection.GLOBAL to Icons.Filled.Public,
        RadioSection.COUNTRIES to Icons.Filled.Radio,
        RadioSection.FAVORITES to Icons.Filled.Favorite,
        RadioSection.RECENT to Icons.Filled.History
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = WatermelonSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
    ) {
        items(RadioSection.entries) { section ->
            FilterChip(
                selected = section == selected,
                onClick = { onSelect(section) },
                label = { Text(section.label) },
                leadingIcon = { Icon(icons.getValue(section), contentDescription = null, modifier = Modifier.size(18.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = WatermelonRed,
                    selectedLabelColor = Color.White,
                    selectedLeadingIconColor = Color.White
                )
            )
        }
    }
}

// ── Global ─────────────────────────────────────────────────────────────────

@Composable
private fun GlobalSection(
    state: RadioUiState,
    viewModel: RadioViewModel,
    onPlay: (RadioStation) -> Unit,
    onOpenRecap: () -> Unit = {},
    onOpenStats: () -> Unit = {}
) {
    LazyColumn(contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current + WatermelonSpacing.lg)) {
        if (RecapViewModel.isRecapSeason()) item(key = "recap") {
            RecapCard(onOpenRecap, onOpenStats, Modifier.padding(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm))
        }
        item(key = "genres") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = WatermelonSpacing.md, vertical = WatermelonSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)
            ) {
                items(radioGenres) { (tag, label) ->
                    FilterChip(
                        selected = state.selectedGenre == tag,
                        onClick = { viewModel.selectGenre(tag) },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = WatermelonRed.copy(alpha = 0.2f),
                            selectedLabelColor = WatermelonRed
                        )
                    )
                }
            }
        }

        if (state.error != null && state.trending.isEmpty()) {
            item(key = "error") {
                WatermelonEmptyState(
                    icon = Icons.Filled.WifiOff,
                    title = "Radio is offline",
                    message = state.error,
                    actionLabel = "Try again",
                    onAction = viewModel::loadGlobal
                )
            }
            return@LazyColumn
        }

        val genreLabel = radioGenres.firstOrNull { it.first == state.selectedGenre }?.second
        if (genreLabel != null) {
            item(key = "genre_header") { WatermelonSectionHeader(title = "$genreLabel stations") }
            stationRows(state.genreStations, state.isGenreLoading, state.favoriteKeys, onPlay, viewModel::toggleFavorite, keyPrefix = "genre")
            return@LazyColumn
        }

        item(key = "trending_header") { WatermelonSectionHeader(title = "Trending now", subtitle = state.languageLabel?.let { "$it stations · change in Settings" } ?: "What people are tuning into") }
        item(key = "trending") {
            if (state.isLoading) {
                LazyRow(contentPadding = PaddingValues(horizontal = WatermelonSpacing.md), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(4) { ShimmerCard(modifier = Modifier.size(140.dp, 180.dp)) }
                }
            } else {
                LazyRow(contentPadding = PaddingValues(horizontal = WatermelonSpacing.md), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.trending, key = { it.key }) { station -> StationTile(station, onClick = { onPlay(station) }) }
                }
            }
        }
        item(key = "top_header") { WatermelonSectionHeader(title = state.languageLabel?.let { "Top voted · $it" } ?: "Top voted worldwide") }
        stationRows(state.topVoted, state.isLoading, state.favoriteKeys, onPlay, viewModel::toggleFavorite, keyPrefix = "top")
    }
}

// ── Countries ──────────────────────────────────────────────────────────────

@Composable
private fun CountriesSection(state: RadioUiState, viewModel: RadioViewModel, onPlay: (RadioStation) -> Unit) {
    val country = state.selectedCountry
    if (country != null) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = WatermelonSpacing.md, top = WatermelonSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { viewModel.selectCountry(null) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "All countries")
                }
                Text("${country.flag}  ${country.name}", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
            }
            LazyColumn(contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current + WatermelonSpacing.lg)) {
                stationRows(state.countryStations, state.isCountryLoading, state.favoriteKeys, onPlay, viewModel::toggleFavorite, keyPrefix = "country")
            }
        }
        return
    }

    LazyColumn(contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current + WatermelonSpacing.lg)) {
        state.homeCountry?.let { home ->
            item(key = "home_header") { WatermelonSectionHeader(title = "Your country") }
            item(key = "home") { CountryRow(home, highlighted = true, onClick = { viewModel.selectCountry(home) }) }
        }
        item(key = "all_header") { WatermelonSectionHeader(title = "All countries", subtitle = "${state.countries.size} countries") }
        if (state.countries.isEmpty()) {
            items(6, key = { "c_shimmer_$it" }) {
                ShimmerCard(modifier = Modifier.fillMaxWidth().padding(horizontal = WatermelonSpacing.md, vertical = 4.dp), height = 56.dp)
            }
        }
        items(state.countries, key = { "c_${it.name}" }) { c ->
            CountryRow(c, highlighted = false, onClick = { viewModel.selectCountry(c) })
        }
    }
}

@Composable
private fun CountryRow(country: RadioCountry, highlighted: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = WatermelonSpacing.md, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (highlighted) WatermelonRed.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface)
            .pressable(onClickLabel = "Open ${country.name}", onClick = onClick)
            .padding(horizontal = WatermelonSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(country.flag, fontSize = 26.sp)
        Spacer(Modifier.width(WatermelonSpacing.md))
        Text(
            country.name,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text("${country.stationcount} stations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ── Search, favorites, recent ──────────────────────────────────────────────

@Composable
private fun SearchResults(state: RadioUiState, onPlay: (RadioStation) -> Unit, onToggleFavorite: (RadioStation) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = LocalMiniPlayerInset.current + WatermelonSpacing.lg)) {
        if (!state.isSearching && state.searchResults.isEmpty()) {
            item {
                WatermelonEmptyState(
                    icon = Icons.Filled.SearchOff,
                    title = "No stations found",
                    message = "Try a station name, a city, or a genre like \"lofi\"."
                )
            }
        } else {
            stationRows(state.searchResults, state.isSearching, state.favoriteKeys, onPlay, onToggleFavorite, keyPrefix = "search")
        }
    }
}

@Composable
private fun SavedList(
    stations: List<RadioStation>,
    favoriteKeys: Set<String>,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector,
    emptyTitle: String,
    emptyMessage: String,
    onPlay: (RadioStation) -> Unit,
    onToggleFavorite: (RadioStation) -> Unit
) {
    if (stations.isEmpty()) {
        WatermelonEmptyState(icon = emptyIcon, title = emptyTitle, message = emptyMessage)
        return
    }
    LazyColumn(contentPadding = PaddingValues(top = WatermelonSpacing.sm, bottom = LocalMiniPlayerInset.current + WatermelonSpacing.lg)) {
        stationRows(stations, false, favoriteKeys, onPlay, onToggleFavorite, keyPrefix = "saved")
    }
}

// ── Station UI ─────────────────────────────────────────────────────────────

private fun LazyListScope.stationRows(
    stations: List<RadioStation>,
    loading: Boolean,
    favoriteKeys: Set<String>,
    onPlay: (RadioStation) -> Unit,
    onToggleFavorite: (RadioStation) -> Unit,
    keyPrefix: String
) {
    if (loading && stations.isEmpty()) {
        items(6, key = { "${keyPrefix}_shimmer_$it" }) {
            ShimmerCard(modifier = Modifier.fillMaxWidth().padding(horizontal = WatermelonSpacing.md, vertical = 4.dp), height = 64.dp)
        }
        return
    }
    items(stations, key = { "${keyPrefix}_${it.key}" }, contentType = { "station" }) { station ->
        StationRow(
            station = station,
            isFavorite = station.key in favoriteKeys,
            onPlay = { onPlay(station) },
            onToggleFavorite = { onToggleFavorite(station) }
        )
    }
}

@Composable
private fun StationRow(station: RadioStation, isFavorite: Boolean, onPlay: () -> Unit, onToggleFavorite: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Play ${station.name}", onClick = onPlay)
            .padding(horizontal = WatermelonSpacing.md, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StationLogo(station, size = 52)
        Spacer(Modifier.width(WatermelonSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                station.name.orEmpty().trim(),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                station.subtitle(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
                tint = if (isFavorite) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StationTile(station: RadioStation, onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(140.dp).pressable(onClickLabel = "Play ${station.name}", onClick = onClick)
    ) {
        StationLogo(station, size = 140)
        Spacer(Modifier.height(WatermelonSpacing.sm))
        Text(
            station.name.orEmpty().trim(),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            listOfNotNull(flagOf(station.countrycode), station.country).joinToString(" "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Station favicon, or a coloured tile with its initial when the station has no usable logo. */
@Composable
private fun StationLogo(station: RadioStation, size: Int) {
    val shape = RoundedCornerShape(if (size > 80) 18.dp else 12.dp)
    val fallback: @Composable () -> Unit = {
        val name = station.name.orEmpty().trim()
        val hue = (name.hashCode() and 0x7fffffff) % 360
        Box(
            Modifier.size(size.dp).clip(shape).background(Color.hsv(hue.toFloat(), 0.55f, 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "♪",
                color = Color.White,
                fontSize = (size / 2.6f).sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
    val favicon = station.favicon?.takeIf { it.startsWith("http") }
    if (favicon == null) {
        fallback()
    } else {
        SubcomposeAsyncImage(
            model = favicon,
            contentDescription = null,
            modifier = Modifier.size(size.dp),
            loading = { fallback() },
            error = { fallback() },
            success = { shown ->
                val width = shown.result.drawable.intrinsicWidth
                // Many stations only have a 32 px logo; stretched it is a blur, so the coloured tile stays.
                when {
                    width in 1 until 64 -> fallback()
                    size > 80 && width in 64 until 250 -> Box(Modifier.size(size.dp).clip(shape).background(Color.White), contentAlignment = Alignment.Center) {
                        this@SubcomposeAsyncImage.SubcomposeAsyncImageContent(Modifier.size((size * 0.6f).dp), contentScale = ContentScale.Fit)
                    }
                    else -> SubcomposeAsyncImageContent(Modifier.size(size.dp).clip(shape).background(Color.White), contentScale = ContentScale.Crop)
                }
            }
        )
    }
}

private fun RadioStation.subtitle(): String {
    val genres = tags.orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }.take(2)
        .joinToString(", ") { t -> t.replaceFirstChar { it.uppercase() } }
    val quality = if (bitrate > 0) "${bitrate} kbps" else null
    return listOfNotNull(flagOf(countrycode), genres.ifBlank { country }, quality).joinToString(" · ")
}

private fun flagOf(code: String?): String? =
    code?.uppercase()?.takeIf { it.length == 2 }?.let { RadioCountry(name = "", stationcount = 0, code = it).flag }
