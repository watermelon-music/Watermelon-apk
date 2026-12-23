package com.watermelon.app.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.data.listening.ListeningSummary
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun range(s: ListeningSummary): String =
    if (s.from.month == s.to.month) "${s.from.dayOfMonth} – ${s.to.format(dayMonth)}" else "${s.from.format(dayMonth)} – ${s.to.format(dayMonth)}"

/** Settings → Listening stats: this week (and past weeks) worked out on the phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListeningStatsScreen(
    onBack: () -> Unit,
    onOpenRecap: () -> Unit,
    viewModel: ListeningStatsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Listening stats", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    val s = state.selected
                    if (s != null && !s.isEmpty) {
                        IconButton(onClick = {
                            val text = buildString {
                                append("My week on Watermelon (${range(s)}): ${s.minutes} minutes")
                                s.topArtists.firstOrNull()?.let { append(", top artist ${it.name}") }
                                s.topSongs.firstOrNull()?.let { append(", top song \"${it.title}\"") }
                                append(". ")
                                append(com.watermelon.data.BuildConfig.WEBSITE_URL.trimEnd('/') + "/#install")
                            }
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
                            }, null))
                        }) { Icon(Icons.Default.Share, "Share") }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        val s = state.selected
        if (state.loading || s == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.primary)
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "head") {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(
                        if (s == state.weeks.firstOrNull()) "This week" else "Week of ${s.from.format(dayMonth)}",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(range(s), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                }
            }
            item(key = "cards_${s.from}") {
                AnimatedContent(targetState = s, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "week") { week ->
                    if (week.isEmpty) EmptyWeek() else WeekCards(week, state.topArtistImage)
                }
            }
            if (!s.isEmpty) {
                item(key = "insights_title") {
                    Text("Your latest insights", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 8.dp))
                }
                item(key = "insights_${s.from}") { Insights(s) }
            }
            item(key = "recap") { RecapBanner(onOpenRecap) }
            if (state.weeks.size > 1) {
                item(key = "past_title") {
                    Text("Past weeks", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 8.dp))
                }
                items(state.weeks, key = { "w_${it.from}" }) { w -> PastWeekRow(w, selected = w == s) { viewModel.select(w) } }
            }
        }
    }
}

@Composable
private fun WeekCards(s: ListeningSummary, artistImage: String?) {
    val colors = MaterialTheme.colorScheme
    val minutes by animateIntAsState(s.minutes, tween(900), label = "minutes")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard {
                Text("Minutes listened", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text("$minutes", style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Black, fontSize = 52.sp))
                Text("${s.plays} plays · ${s.activeDays} days", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            s.topSongs.firstOrNull()?.let { song ->
                StatCard {
                    Text("Top song", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    Text(song.title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    Cover(song.coverUrl, Icons.Default.MusicNote, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                    Text("${song.plays} plays", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            s.topArtists.firstOrNull()?.let { artist ->
                StatCard {
                    Text("Top artist", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    Text(artist.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Cover(artistImage ?: artist.coverUrl, Icons.Default.Person, Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape))
                    Text("${artist.minutes} min · ${artist.plays} plays", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun StatCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp)
    ) { content() }
}

@Composable
private fun Cover(url: String?, fallback: ImageVector, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Icon(fallback, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
        val sharp = com.watermelon.data.listening.ImageSize.hiRes(LocalContext.current, url)
        if (!sharp.isNullOrBlank()) AsyncImage(model = sharp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun EmptyWeek() {
    StatCard {
        Text("No listening yet this week", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
        Text("Play some music and your stats appear here. Everything is worked out on your phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Colourful insight cards, each a fact from the week. */
@Composable
private fun Insights(s: ListeningSummary) {
    data class Insight(val big: String, val small: String, val image: String?, val bg: List<Color>, val ink: Color)
    val list = buildList {
        s.topArtists.firstOrNull()?.let {
            add(Insight("You spent ${it.minutes} minutes with ${it.name}", "${it.songs} different songs", it.coverUrl, listOf(Color(0xFFFFD6E0), Color(0xFFF7A8BE)), Color(0xFF5A0F2A)))
        }
        if (s.uniqueArtists >= 3) add(
            Insight("${s.topFiveArtistShare}% of your music came from your top 5 artists", s.topArtists.take(4).joinToString(", ") { it.name }, s.topArtists.getOrNull(1)?.coverUrl,
                listOf(Color(0xFFCDEFE0), Color(0xFF8ED6B6)), Color(0xFF0E3B27))
        )
        s.dayPart?.let { part ->
            add(Insight("${part.persona}: ${s.dayPartShare[part] ?: 0}% of your listening was in the ${part.label.lowercase()}", part.blurb, null,
                listOf(Color(0xFF2B2D5C), Color(0xFF14152E)), Color.White))
        }
        add(Insight("${s.uniqueSongs} songs from ${s.uniqueArtists} artists", "You're a${if (s.listenerType == "Explorer") "n" else ""} ${s.listenerType} this week", s.topSongs.getOrNull(1)?.coverUrl,
            listOf(Color(0xFFFFE7B8), Color(0xFFFFC56B)), Color(0xFF4A2A00)))
        if (s.busiestDay != null && s.busiestDayMinutes > 0) add(
            Insight("${s.busiestDay!!.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }} was your biggest day", "${s.busiestDayMinutes} minutes of music", null,
                listOf(Color(0xFFE3D7FF), Color(0xFFB79CFF)), Color(0xFF2A1260))
        )
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list) { ins ->
            Column(
                Modifier.width(200.dp).height(250.dp).clip(RoundedCornerShape(20.dp))
                    .background(Brush.verticalGradient(ins.bg)).padding(16.dp)
            ) {
                if (ins.image != null) {
                    AsyncImage(ins.image, null, contentScale = ContentScale.Crop, modifier = Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)))
                } else {
                    Icon(Icons.Default.AutoAwesome, null, tint = ins.ink, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.weight(1f))
                Text(ins.big, color = ins.ink, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black, lineHeight = 26.sp), maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(ins.small, color = ins.ink.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun RecapBanner(onOpen: () -> Unit) {
    val year = RecapViewModel.recapYear()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFB3123A), Color(0xFF1E7A46))))
            .clickable(onClick = onOpen).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Your $year Recap", color = Color.White, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
            Text("Your year in music, story by story", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Color.White)
    }
}

@Composable
private fun PastWeekRow(w: ListeningSummary, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceVariant)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(w.topSongs.firstOrNull()?.coverUrl, Icons.Default.MusicNote, Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(range(w), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            Text(
                if (w.isEmpty) "No listening" else "${w.minutes} min · ${w.topArtists.firstOrNull()?.name ?: ""}",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.Default.ChevronRight, null, tint = colors.onSurfaceVariant)
    }
}
