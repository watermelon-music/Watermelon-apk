package com.watermelon.app.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.data.listening.ListeningSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Colours for one slide: two gradient stops, a glow colour and the text colour. */
private data class Palette(val a: Color, val b: Color, val glow: Color, val ink: Color = Color.White)

private val Crimson = Palette(Color(0xFFB3123A), Color(0xFF3A0716), Color(0xFFFF5C8A))
private val Rind = Palette(Color(0xFF1E7A46), Color(0xFF07261A), Color(0xFF7CF2B0))
private val Night = Palette(Color(0xFF2B2D7A), Color(0xFF0B0B22), Color(0xFF8C8CFF))
private val Sunset = Palette(Color(0xFFFF7A45), Color(0xFF5A1430), Color(0xFFFFC56B))
private val Flesh = Palette(Color(0xFFFF4F6D), Color(0xFF8E0F3A), Color(0xFFFFD0DA))
private val Seeds = Palette(Color(0xFF1A1A1A), Color(0xFF000000), Color(0xFFFF3B5C))

private const val SLIDE_MS = 6500

/** The yearly Recap: story slides built on the phone from the user's own listening. */
@Composable
fun RecapScreen(onClose: () -> Unit, viewModel: RecapViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val s = state.summary

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.loading || s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFFFF4F6D))
            }
            !s.hasEnoughForRecap -> NotEnough(state.year, onClose)
            else -> Stories(state.year, s, state.artistImages, onClose)
        }
    }
}

@Composable
private fun Stories(year: Int, s: ListeningSummary, images: Map<String, String>, onClose: () -> Unit) {
    val slides: List<Pair<Palette, @Composable (Boolean) -> Unit>> = remember(s, images) {
        buildList {
            add(Crimson to { a -> IntroSlide(year, a) })
            add(Rind to { a -> MinutesSlide(s, a) })
            s.topArtists.firstOrNull()?.let { top -> add(Sunset to { a -> TopArtistSlide(top.name, images[top.name] ?: top.coverUrl, top.minutes, top.plays, a) }) }
            if (s.topArtists.size >= 3) add(Night to { a -> TopListSlide("Your top artists", s.topArtists.take(5).map { Triple(it.name, "${it.minutes} min", images[it.name] ?: it.coverUrl) }, true, a) })
            s.topSongs.firstOrNull()?.let { top -> add(Flesh to { a -> TopSongSlide(top.title, top.artist, top.coverUrl, top.plays, a) }) }
            if (s.topSongs.size >= 3) add(Crimson to { a -> TopListSlide("Your top songs", s.topSongs.take(5).map { Triple(it.title, "${it.artist} · ${playsText(it.plays)}", it.coverUrl) }, false, a) })
            // Older listening has no dates, so its months can't be compared.
            if (s.older == null && s.buckets.count { it > 0 } > 1) add(Rind to { a -> MonthsSlide(s, a) })
            s.dayPart?.let { add(Night to { a -> PersonaSlide(s, a) }) }
            add(Sunset to { a -> MomentsSlide(s, a) })
            add(Seeds to { a -> SummarySlide(year, s, images[s.topArtists.firstOrNull()?.name] ?: s.topArtists.firstOrNull()?.coverUrl, a, onClose) })
        }
    }
    var index by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    // Auto-advance; the last slide stays until closed.
    LaunchedEffect(index, paused) {
        if (paused) { progress.stop(); return@LaunchedEffect }
        if (index == slides.lastIndex) { progress.snapTo(1f); return@LaunchedEffect }
        val remaining = ((1f - progress.value) * SLIDE_MS).toInt().coerceAtLeast(1)
        progress.animateTo(1f, tween(remaining, easing = LinearEasing))
        progress.snapTo(0f)
        index++
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun go(to: Int) { scope.launch { progress.snapTo(0f) }; index = to.coerceIn(0, slides.lastIndex) }

    val (palette, content) = slides[index]
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(slides.size) {
            detectTapGestures(
                onPress = { paused = true; tryAwaitRelease(); paused = false },
                onTap = { pos -> if (pos.x < size.width / 3f) go(index - 1) else if (index < slides.lastIndex) go(index + 1) }
            )
        }
    ) {
        AnimatedBackground(palette)
        androidx.compose.animation.AnimatedContent(
            targetState = index,
            transitionSpec = {
                (fadeIn(tween(350)) + androidx.compose.animation.scaleIn(tween(350), initialScale = 0.96f)) togetherWithFade 250
            },
            label = "slide"
        ) { i ->
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = 36.dp)) {
                slides[i].second(i == index)
            }
        }
        // Progress bars + close
        Column(Modifier.statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    val f = when { i < index -> 1f; i == index -> progress.value; else -> 0f }
                    Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(Color.White))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(com.watermelon.core.designsystem.R.drawable.app_logo), null, Modifier.size(22.dp).clip(CircleShape))
                Spacer(Modifier.width(8.dp))
                Text("Watermelon Recap", color = Color.White, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            }
        }
    }
}

private infix fun androidx.compose.animation.EnterTransition.togetherWithFade(ms: Int) =
    androidx.compose.animation.ContentTransform(this, androidx.compose.animation.fadeOut(tween(ms)))

/** Slow-moving gradient with drifting glows. */
@Composable
private fun AnimatedBackground(p: Palette) {
    val t = rememberInfiniteTransition(label = "bg")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    val pulse by t.animateFloat(0.85f, 1.15f, infiniteRepeatable(tween(4000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    val a by androidx.compose.animation.animateColorAsState(p.a, tween(600), label = "a")
    val b by androidx.compose.animation.animateColorAsState(p.b, tween(600), label = "b")
    val glow by androidx.compose.animation.animateColorAsState(p.glow, tween(600), label = "g")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(listOf(a, b), start = Offset(0f, size.height * drift * 0.3f), end = Offset(size.width, size.height)))
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.45f), Color.Transparent), center = Offset(size.width * (0.15f + 0.6f * drift), size.height * 0.22f), radius = size.width * 0.6f * pulse),
            radius = size.width * 0.6f * pulse, center = Offset(size.width * (0.15f + 0.6f * drift), size.height * 0.22f))
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.28f), Color.Transparent), center = Offset(size.width * (0.9f - 0.5f * drift), size.height * 0.8f), radius = size.width * 0.7f),
            radius = size.width * 0.7f, center = Offset(size.width * (0.9f - 0.5f * drift), size.height * 0.8f))
    }
}

/** Fades and slides [content] in [delayMs] after the slide becomes active. */
@Composable
private fun Reveal(active: Boolean, delayMs: Int, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (active) { delay(delayMs.toLong()); shown = true } }
    AnimatedVisibility(shown, enter = fadeIn(tween(500)) + slideInVertically(tween(500)) { it / 3 }) { content() }
}

@Composable
private fun Big(text: String, size: Int = 44, align: TextAlign = TextAlign.Start) =
    Text(text, color = Color.White, fontSize = size.sp, lineHeight = (size * 1.08).sp, fontWeight = FontWeight.Black, textAlign = align)

@Composable
private fun Small(text: String, align: TextAlign = TextAlign.Start) =
    Text(text, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium, textAlign = align)

@Composable
private fun SlideColumn(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center) { content() }
}

@Composable
private fun IntroSlide(year: Int, active: Boolean) {
    val spin = rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "r")
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Reveal(active, 100) {
            Image(painterResource(com.watermelon.core.designsystem.R.drawable.app_logo), null,
                Modifier.size(120.dp).rotate(spin.value).clip(CircleShape).background(Color.White))
        }
        Spacer(Modifier.height(28.dp))
        Reveal(active, 400) { Small("Your year on Watermelon", TextAlign.Center) }
        Reveal(active, 700) { Big("$year", 96, TextAlign.Center) }
        Reveal(active, 1100) { Small("Let's look back at what you played.", TextAlign.Center) }
    }
}

private fun playsText(n: Int) = if (n == 1) "1 play" else "%,d plays".format(n)

@Composable
private fun MinutesSlide(s: ListeningSummary, active: Boolean) {
    val minutes by animateIntAsState(if (active) s.minutes else 0, tween(2200, easing = FastOutSlowInEasing), label = "m")
    SlideColumn {
        Reveal(active, 100) { Small("This year you listened for") }
        Reveal(active, 300) { Big("%,d".format(minutes), 72) }
        Reveal(active, 300) { Big("minutes", 40) }
        Spacer(Modifier.height(18.dp))
        val hours = s.minutes / 60
        Reveal(active, 1600) {
            Small(
                when {
                    hours >= 48 -> "That's ${hours / 24} full days of music."
                    hours >= 1 -> "That's about $hours hours of music."
                    else -> "Every minute counts."
                }
            )
        }
        // The same numbers, and the same note, as on the listening stats screen.
        Reveal(active, 2000) {
            Small(listOfNotNull(
                playsText(s.plays),
                s.uniqueSongs.takeIf { it > 0 }?.let { if (it == 1) "1 song" else "$it songs" },
                s.uniqueArtists.takeIf { it > 0 }?.let { if (it == 1) "1 artist" else "$it artists" }
            ).joinToString(" · "))
        }
        if (s.uniqueSongs > 0) s.older?.let { older ->
            Reveal(active, 2300) { Small("Songs and artists since ${older.songsFrom.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH))}") }
        }
    }
}

@Composable
private fun Photo(url: String?, fallback: ImageVector, modifier: Modifier) {
    Box(modifier.background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(fallback, null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(48.dp))
        val sharp = com.watermelon.data.listening.ImageSize.hiRes(LocalContext.current, url)
        if (!sharp.isNullOrBlank()) AsyncImage(sharp, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun TopArtistSlide(name: String, image: String?, minutes: Int, plays: Int, active: Boolean) {
    val scale by animateFloatAsState(if (active) 1f else 0.6f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow), label = "s")
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Reveal(active, 100) { Small("Your top artist of the year", TextAlign.Center) }
        Spacer(Modifier.height(20.dp))
        Photo(image, Icons.Default.Person, Modifier.size(230.dp).scale(scale).clip(CircleShape))
        Spacer(Modifier.height(24.dp))
        Reveal(active, 700) { Big(name, 40, TextAlign.Center) }
        Reveal(active, 1100) { Small("%,d minutes · %s".format(minutes, playsText(plays)), TextAlign.Center) }
    }
}

@Composable
private fun TopListSlide(title: String, rows: List<Triple<String, String, String?>>, round: Boolean, active: Boolean) {
    SlideColumn {
        Reveal(active, 100) { Big(title, 36) }
        Spacer(Modifier.height(22.dp))
        rows.forEachIndexed { i, (name, sub, img) ->
            Reveal(active, 350 + i * 220) {
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(34.dp))
                    Photo(img, if (round) Icons.Default.Person else Icons.Default.MusicNote,
                        Modifier.size(58.dp).clip(if (round) CircleShape else RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sub, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopSongSlide(title: String, artist: String, cover: String?, plays: Int, active: Boolean) {
    val spin = rememberInfiniteTransition(label = "vinyl").animateFloat(0f, 360f, infiniteRepeatable(tween(8000, easing = LinearEasing)), label = "v")
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Reveal(active, 100) { Small(if (plays == 1) "Your top song" else "The song you couldn't stop playing", TextAlign.Center) }
        Spacer(Modifier.height(22.dp))
        Reveal(active, 250) {
            // Cover as a spinning record.
            Box(Modifier.size(240.dp).rotate(spin.value).clip(CircleShape).background(Color(0xFF111111)), contentAlignment = Alignment.Center) {
                Photo(cover, Icons.Default.MusicNote, Modifier.size(240.dp).clip(CircleShape))
                Box(Modifier.size(46.dp).clip(CircleShape).background(Color(0xFF111111)))
                Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.8f)))
            }
        }
        Spacer(Modifier.height(24.dp))
        Reveal(active, 700) { Big(title, 34, TextAlign.Center) }
        Reveal(active, 900) { Small(artist, TextAlign.Center) }
        Reveal(active, 1300) { Small(if (plays == 1) "Played once" else "Played %,d times".format(plays), TextAlign.Center) }
    }
}

@Composable
private fun MonthsSlide(s: ListeningSummary, active: Boolean) {
    val max = (s.buckets.maxOrNull() ?: 0).coerceAtLeast(1)
    val bestMonth = s.buckets.withIndex().maxByOrNull { it.value }?.index ?: 0
    val monthName = java.time.Month.of(bestMonth + 1).getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    SlideColumn {
        Reveal(active, 100) { Small("Your biggest month was") }
        Reveal(active, 300) { Big(monthName, 52) }
        Reveal(active, 500) { Small("%,d minutes of music".format(s.buckets.getOrElse(bestMonth) { 0 })) }
        Spacer(Modifier.height(30.dp))
        Row(Modifier.fillMaxWidth().height(200.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            s.buckets.withIndex().filter { it.value > 0 }.forEach { (i, v) ->
                val target = if (active) v.toFloat() / max else 0f
                val h by animateFloatAsState(target, tween(900, delayMillis = 600 + i * 70, easing = FastOutSlowInEasing), label = "bar$i")
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(h.coerceAtLeast(0.02f) * 0.9f).clip(RoundedCornerShape(6.dp))
                            .background(if (i == bestMonth) Color.White else Color.White.copy(alpha = 0.4f))
                    )
                    Text(java.time.Month.of(i + 1).getDisplayName(TextStyle.NARROW, Locale.ENGLISH), color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun PersonaSlide(s: ListeningSummary, active: Boolean) {
    val part = s.dayPart ?: return
    SlideColumn {
        Reveal(active, 100) { Small("Your listening personality") }
        Reveal(active, 300) { Big(part.persona, 54) }
        Reveal(active, 600) { Small(part.blurb) }
        Spacer(Modifier.height(26.dp))
        com.watermelon.data.listening.DayPart.values().forEachIndexed { i, p ->
            val share = s.dayPartShare[p] ?: 0
            val w by animateFloatAsState(if (active) share / 100f else 0f, tween(900, delayMillis = 800 + i * 150), label = "p$i")
            Column(Modifier.padding(vertical = 6.dp)) {
                Row { Text(p.label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); Text("$share%", color = Color.White, fontWeight = FontWeight.Bold) }
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(w).clip(RoundedCornerShape(5.dp)).background(if (p == part) Color.White else Color.White.copy(alpha = 0.6f)))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Reveal(active, 1600) { Small("And you're ${if (s.listenerType == "Explorer" || s.listenerType == "All-Rounder") "an" else "a"} ${s.listenerType}: ${s.discoveryShare}% of your songs were one-time discoveries.") }
    }
}

@Composable
private fun MomentsSlide(s: ListeningSummary, active: Boolean) {
    val fmt = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    val streak by animateIntAsState(if (active) s.longestStreak else 0, tween(1500), label = "st")
    SlideColumn {
        Reveal(active, 100) { Small("Your longest streak") }
        Reveal(active, 300) { Big(if (s.longestStreak == 1) "1 day" else "$streak days", 60) }
        Reveal(active, 500) { Small(if (s.older == null) "of music in a row, and ${s.activeDays} days with music this year." else "of music in a row.") }
        Spacer(Modifier.height(30.dp))
        s.busiestDay?.let { day ->
            Reveal(active, 1100) { Small(s.older?.let { "Your biggest day since ${it.songsFrom.format(fmt)}" } ?: "Your biggest day") }
            Reveal(active, 1300) { Big(day.format(fmt), 40) }
            Reveal(active, 1500) { Small("${s.busiestDayMinutes} minutes of music in one day.") }
        }
        s.firstPlay?.takeIf { s.older == null }?.let { first ->
            Spacer(Modifier.height(24.dp))
            Reveal(active, 2000) { Small("Your first song of the year: \"${first.title}\"") }
        }
    }
}

@Composable
private fun SummarySlide(year: Int, s: ListeningSummary, artistImage: String?, active: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val tilt by animateFloatAsState(if (active) 0f else 8f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "tilt")
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.fillMaxWidth().graphicsLayer { rotationZ = tilt }.clip(RoundedCornerShape(28.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFFFF4F6D), Color(0xFFB3123A), Color(0xFF1E7A46))))
                .padding(22.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Photo(artistImage, Icons.Default.Person, Modifier.size(84.dp).clip(CircleShape))
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("My $year Recap", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Text(
                        if (RecapViewModel.isNewYearsDay()) "Happy New Year ${year + 1}! 🎉" else "Watermelon",
                        color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Top artists", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    s.topArtists.take(5).forEachIndexed { i, a -> Text("${i + 1} ${a.name}", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Top songs", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    s.topSongs.take(5).forEachIndexed { i, t -> Text("${i + 1} ${t.title}", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Minutes", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    Text("%,d".format(s.minutes), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                }
                Column(Modifier.weight(1f)) {
                    Text("Personality", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    Text(s.dayPart?.persona ?: s.listenerType, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    val text = buildString {
                        append("My $year on Watermelon: %,d minutes".format(s.minutes))
                        s.topArtists.firstOrNull()?.let { append(", top artist ${it.name}") }
                        s.topSongs.firstOrNull()?.let { append(", top song \"${it.title}\"") }
                        s.dayPart?.let { append(", ${it.persona}") }
                        append(". Get your Recap: ")
                        append(com.watermelon.data.BuildConfig.WEBSITE_URL.trimEnd('/') + "/#install")
                    }
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, null))
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
            ) {
                Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share", fontWeight = FontWeight.Bold)
            }
            Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.18f), contentColor = Color.White)) {
                Text("Done", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun NotEnough(year: Int, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        AnimatedBackground(Crimson)
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(com.watermelon.core.designsystem.R.drawable.app_logo), null, Modifier.size(96.dp).clip(CircleShape).background(Color.White))
            Spacer(Modifier.height(20.dp))
            Big("Your $year Recap is warming up", 32, TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Small("Play a few more songs and come back. Your Recap is built on your phone from what you listen to.", TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Close") }
        }
    }
}
