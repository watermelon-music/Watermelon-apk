package com.watermelon.app.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.core.designsystem.layout.LocalMiniPlayerInset
import com.watermelon.data.listening.DayPart
import com.watermelon.data.listening.ListeningSummary
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// Watermelon palette for this screen: flesh red, rind green, seed black, pale rind.
private val Flesh = Color(0xFFFF4F6D)
private val FleshDeep = Color(0xFFB3123A)
private val Rind = Color(0xFF2FBF71)
private val RindDeep = Color(0xFF0E5A34)
private val Pale = Color(0xFFFFD6DE)
private val PartColors = mapOf(
    DayPart.MORNING to Color(0xFFFFB547),
    DayPart.AFTERNOON to Color(0xFFFF7A59),
    DayPart.EVENING to Flesh,
    DayPart.NIGHT to Color(0xFF7C7CFF)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListeningStatsScreen(
    onBack: () -> Unit,
    onOpenRecap: () -> Unit,
    viewModel: ListeningStatsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Your listening", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    state.summary?.takeIf { !it.isEmpty }?.let { s ->
                        IconButton(onClick = { context.startActivity(Intent.createChooser(shareText(state.title, s), "Share")) }) {
                            Icon(Icons.Default.Share, "Share")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = LocalMiniPlayerInset.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "period") { PeriodPicker(state, viewModel::setPeriod, viewModel::older, viewModel::newer) }

            val s = state.summary
            when {
                state.loading && s == null -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Flesh) }
                }
                s == null || s.isEmpty -> item(key = "empty") { Empty(state.title) }
                else -> {
                    item(key = "hero") { MinutesCard(state.title, s, state.loading) }
                    item(key = "rhythm") { Section("Your rhythm") { Rhythm(s, state.period) } }
                    item(key = "parts") { Section("When you listen") { DayParts(s) } }
                    if (s.topSongs.isNotEmpty()) item(key = "songs") { Section("On repeat") { OnRepeat(s) } }
                    if (s.topArtists.isNotEmpty()) item(key = "artists") { Section("Your artists") { Artists(s, state.artistImages) } }
                    item(key = "highlights") { Highlights(s) }
                }
            }
            item(key = "recap") { RecapCard(onOpenRecap = onOpenRecap, onOpenStats = null, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

// ── Period picker: Week / Month / Year + back/forward ─────────────────────────

@Composable
private fun PeriodPicker(state: StatsUiState, onPeriod: (StatsPeriod) -> Unit, onOlder: () -> Unit, onNewer: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)
        ) {
            StatsPeriod.values().forEach { p ->
                val on = p == state.period
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(50))
                        .background(if (on) Flesh else Color.Transparent)
                        .clickable { onPeriod(p) }.padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(p.label, fontWeight = FontWeight.Bold, color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onOlder) { Icon(Icons.Default.ChevronLeft, "Earlier") }
            AnimatedContent(state.title, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "title", modifier = Modifier.weight(1f)) { t ->
                Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            IconButton(onClick = onNewer, enabled = state.canGoForward) { Icon(Icons.Default.ChevronRight, "Later") }
        }
    }
}

// ── Hero: minutes on a watermelon slice ───────────────────────────────────────

@Composable
private fun MinutesCard(title: String, s: ListeningSummary, refreshing: Boolean) {
    val minutes by animateIntAsState(s.minutes, tween(1100, easing = FastOutSlowInEasing), label = "minutes")
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(Flesh, FleshDeep)))
    ) {
        // Rind along the bottom and a few seeds, drawn.
        Canvas(Modifier.matchParentSize()) {
            drawRect(Pale.copy(alpha = 0.9f), topLeft = Offset(0f, size.height - 30f), size = Size(size.width, 12f))
            drawRect(Rind, topLeft = Offset(0f, size.height - 18f), size = Size(size.width, 18f))
            val seed = Color(0xFF2A0A12).copy(alpha = 0.55f)
            listOf(0.72f to 0.18f, 0.84f to 0.32f, 0.66f to 0.40f, 0.9f to 0.12f, 0.78f to 0.52f).forEach { (x, y) ->
                drawOval(seed, topLeft = Offset(size.width * x, size.height * y), size = Size(14f, 22f))
            }
        }
        Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 40.dp)) {
            Text(title.uppercase(Locale.getDefault()), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%,d".format(minutes), color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Black, lineHeight = 64.sp)
                Spacer(Modifier.width(8.dp))
                Text("min", color = Color.White.copy(alpha = 0.9f), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp))
            }
            Text(
                when {
                    s.minutes >= 60 * 24 -> "That's ${s.minutes / (60 * 24)} full days of music."
                    s.minutes >= 60 -> "That's ${s.minutes / 60} h ${s.minutes % 60} min of music."
                    else -> "Every minute counts."
                },
                color = Color.White.copy(alpha = 0.9f)
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("${s.plays}", "plays"); Chip("${s.uniqueSongs}", "songs"); Chip("${s.uniqueArtists}", "artists")
            }
            s.older?.let { older ->
                Text(
                    "Plays, songs and artists are saved since ${older.songsFrom.format(DateTimeFormatter.ofPattern("d MMMM"))}. " +
                        "Before that only your total time was kept (%,d plays on the leaderboard).".format(older.entries),
                    color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)
                )
            }
            if (refreshing) Text("Updating…", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun Chip(value: String, label: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.18f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(value, color = Color.White, fontWeight = FontWeight.Black)
        Spacer(Modifier.width(4.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(18.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        content()
    }
}

// ── Rhythm: bars per day (week/month) or month (year), growing in ─────────────

@Composable
private fun Rhythm(s: ListeningSummary, period: StatsPeriod) {
    val values = s.buckets
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val grow = remember(s) { Animatable(0f) }
    LaunchedEffect(s) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val labels: List<String> = when (period) {
        StatsPeriod.WEEK -> (0 until values.size).map { s.from.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()) }
        StatsPeriod.MONTH -> (0 until values.size).map { i -> if (i % 5 == 0) "${i + 1}" else "" }
        StatsPeriod.YEAR -> (1..12).map { java.time.Month.of(it).getDisplayName(TextStyle.NARROW, Locale.getDefault()) }
    }
    val peak = values.indexOf(values.maxOrNull())
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        val n = values.size.coerceAtLeast(1)
        val gap = if (n > 14) 3f else 10f
        val w = (size.width - gap * (n - 1)) / n
        values.forEachIndexed { i, v ->
            val x = i * (w + gap)
            drawRoundRect(track, topLeft = Offset(x, 0f), size = Size(w, size.height), cornerRadius = CornerRadius(w / 2))
            val h = size.height * (v.toFloat() / max) * grow.value
            if (h > 0f) drawRoundRect(
                if (i == peak) Brush.verticalGradient(listOf(Flesh, FleshDeep)) else Brush.verticalGradient(listOf(Rind, RindDeep)),
                topLeft = Offset(x, size.height - h), size = Size(w, h), cornerRadius = CornerRadius(w / 2)
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth()) {
        labels.forEach { l -> Text(l, Modifier.weight(1f), fontSize = 11.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
    }
    s.busiestDay?.let { d ->
        Spacer(Modifier.height(10.dp))
        Text(
            "Biggest day: ${d.format(DateTimeFormatter.ofPattern("EEEE, d MMM"))} · ${s.busiestDayMinutes} min",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ── Time of day: one stacked bar + persona ───────────────────────────────────

@Composable
private fun DayParts(s: ListeningSummary) {
    val grow = remember(s) { Animatable(0f) }
    LaunchedEffect(s) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    s.dayPart?.let { p ->
        Text(p.persona, color = PartColors[p] ?: Flesh, fontSize = 26.sp, fontWeight = FontWeight.Black)
        Text(p.blurb, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
    }
    val parts = DayPart.values()
    Canvas(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(50))) {
        var x = 0f
        val total = parts.sumOf { s.dayPartShare[it] ?: 0 }.coerceAtLeast(1)
        parts.forEach { p ->
            val w = size.width * ((s.dayPartShare[p] ?: 0).toFloat() / total) * grow.value
            drawRect(PartColors.getValue(p), topLeft = Offset(x, 0f), size = Size(w, size.height))
            x += w
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        parts.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(PartColors.getValue(p)))
                Spacer(Modifier.width(5.dp))
                Text("${p.label.removeSuffix("s").replace("Late night", "Night")} ${s.dayPartShare[p] ?: 0}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── Top songs ────────────────────────────────────────────────────────────────

@Composable
private fun OnRepeat(s: ListeningSummary) {
    val best = s.topSongs.first().plays.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        s.topSongs.take(5).forEachIndexed { i, song ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", Modifier.width(26.dp), fontSize = 20.sp, fontWeight = FontWeight.Black, color = if (i == 0) Flesh else MaterialTheme.colorScheme.onSurfaceVariant)
                Cover(song.coverUrl, 52.dp, RoundedCornerShape(12.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(Modifier.fillMaxWidth(song.plays.toFloat() / best).fillMaxHeight().clip(RoundedCornerShape(50)).background(if (i == 0) Flesh else Rind))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("${song.plays}×", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── Top artists ──────────────────────────────────────────────────────────────

@Composable
private fun Artists(s: ListeningSummary, images: Map<String, String>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(s.topArtists.take(6), key = { it.name }) { a ->
            val i = s.topArtists.indexOf(a)
            Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Cover(images[a.name] ?: a.coverUrl, 92.dp, CircleShape)
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(if (i == 0) Flesh else Rind),
                        contentAlignment = Alignment.Center
                    ) { Text("${i + 1}", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp) }
                }
                Spacer(Modifier.height(8.dp))
                Text(a.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text("${a.minutes} min", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── Highlights: 2x2 tiles ────────────────────────────────────────────────────

@Composable
private fun Highlights(s: ListeningSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Icons.Default.LocalFireDepartment, "${s.longestStreak} days", "Longest streak", Color(0xFFFF7A59), Modifier.weight(1f))
            Tile(Icons.Default.Today, "${s.activeDays}", s.older?.let { "Days with music since ${it.songsFrom.format(DateTimeFormatter.ofPattern("d MMM"))}" } ?: "Days with music", Rind, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Icons.Default.Explore, s.listenerType, "${s.discoveryShare}% new songs", Color(0xFF7C7CFF), Modifier.weight(1f))
            Tile(Icons.Default.Star, "${s.topFiveArtistShare}%", "From your top 5 artists", Flesh, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, value: String, label: String, tint: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

// ── Bits ─────────────────────────────────────────────────────────────────────

@Composable
private fun Cover(url: String?, size: androidx.compose.ui.unit.Dp, shape: androidx.compose.ui.graphics.Shape) {
    val sharp = com.watermelon.data.listening.ImageSize.hiRes(LocalContext.current, url)
    Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!sharp.isNullOrBlank()) AsyncImage(sharp, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun Empty(title: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(Flesh, FleshDeep))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Nothing played ${title.lowercase(Locale.getDefault())}", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text("Songs you listen to for 30 seconds or more show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

private fun shareText(title: String, s: ListeningSummary): Intent {
    val text = buildString {
        append("My Watermelon listening · $title\n")
        append(if (s.older == null) "${s.minutes} minutes · ${s.plays} plays\n" else "${s.minutes} minutes\n")
        s.topArtists.firstOrNull()?.let { append("Top artist: ${it.name}\n") }
        s.topSongs.firstOrNull()?.let { append("On repeat: ${it.title} – ${it.artist}\n") }
        s.dayPart?.let { append("I'm a ${it.persona}") }
    }
    return Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
}
