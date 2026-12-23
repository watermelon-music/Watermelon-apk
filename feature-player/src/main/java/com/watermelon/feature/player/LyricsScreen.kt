package com.watermelon.feature.player

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.watermelon.core.designsystem.layout.isLandscape
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.domain.model.LyricLine
import com.watermelon.domain.model.Lyrics
import com.watermelon.domain.model.lineAt
import kotlinx.coroutines.delay

/** The line lights up just before it is sung, so it can be read in time. */
private const val LEAD_MS = 150L

/** After scrolling by hand, the lyrics go back to the song by themselves. */
private const val RETURN_TO_SONG_MS = 4_000L

/** Full-screen lyrics that follow the song. Tapping a line plays from there. */
@Composable
fun LyricsScreen(onClose: () -> Unit, viewModel: PlayerViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val landscape = isLandscape()
    KeepScreenOn(state.isPlaying)

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Box(Modifier.fillMaxSize()) {
            AsyncImage(
                model = state.artworkUrl.takeIf { it.isNotBlank() } ?: com.watermelon.core.designsystem.R.drawable.app_logo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(80.dp).alpha(0.35f)
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.85f)
                        )
                    )
                )
            )
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close lyrics", modifier = Modifier.size(30.dp))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(
                            state.currentTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            state.currentArtist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (landscape) LyricsControls(state, viewModel, compact = true)
                }

                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val lyrics = state.lyrics
                    when {
                        state.isLyricsLoading -> CircularProgressIndicator(color = WatermelonRed, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                        lyrics == null -> LyricsMessage(if (state.isRadioStream) "Radio has no lyrics" else "No lyrics found for this song")
                        else -> FullLyrics(state, lyrics, onLineClick = { viewModel.seekTo(it.startMs) })
                    }
                }

                if (!landscape) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
                        PlayerSeekBar(state, onSeek = viewModel::seekTo)
                        Spacer(Modifier.height(8.dp))
                        LyricsControls(state, viewModel, compact = false, modifier = Modifier.align(Alignment.CenterHorizontally))
                    }
                }
            }
        }
    }
}

@Composable
private fun FullLyrics(state: PlayerUiState, lyrics: Lyrics, onLineClick: (LyricLine) -> Unit) {
    val lines = remember(lyrics, state.durationMs) { lyrics.timedFor(state.durationMs) }
    if (lines != null) {
        FollowingLyrics(
            lines = lines,
            active = rememberActiveLine(lines, state),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            lineSpacing = 12.dp,
            sidePadding = 24.dp,
            anchor = 0.32f,
            onLineClick = onLineClick,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .fadingEdges()
                .verticalScroll(remember(lyrics) { androidx.compose.foundation.ScrollState(0) })
                .padding(horizontal = 24.dp, vertical = 32.dp)
        ) {
            Text(
                "These lyrics have no timing for this version of the song. Scroll to read along.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))
            Text(
                lyrics.text,
                style = MaterialTheme.typography.titleLarge.copy(lineHeight = MaterialTheme.typography.headlineMedium.lineHeight),
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

/** Lyrics preview in the player: it follows the song, and a tap opens it full screen. */
@Composable
internal fun LyricsCard(state: PlayerUiState, lyrics: Lyrics, onOpen: () -> Unit) {
    val lines = remember(lyrics, state.durationMs) { lyrics.timedFor(state.durationMs) }
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = "Open lyrics full screen", onClick = onOpen),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Lyrics", style = MaterialTheme.typography.titleMedium, color = WatermelonRed, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpen) {
                Icon(
                    Icons.Filled.OpenInFull,
                    contentDescription = "Full screen lyrics",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        if (lines != null) {
            FollowingLyrics(
                lines = lines,
                active = rememberActiveLine(lines, state),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                lineSpacing = 6.dp,
                sidePadding = 16.dp,
                anchor = 0.3f,
                onLineClick = null,
                modifier = Modifier.fillMaxWidth().height(200.dp)
            )
        } else {
            Text(
                lyrics.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            )
        }
    }
}

/**
 * Which line is being sung. The player reports its position four times a second; between two
 * reports the next line's own start time is waited for, so lines change on time.
 */
@Composable
private fun rememberActiveLine(lines: List<LyricLine>, state: PlayerUiState): Int {
    val position = state.positionMs + LEAD_MS
    val moving = state.isPlaying && !state.isBuffering
    var active by remember(lines) { mutableIntStateOf(lines.lineAt(position)) }
    LaunchedEffect(lines, position, moving) {
        val since = SystemClock.elapsedRealtime()
        while (true) {
            val now = position + if (moving) SystemClock.elapsedRealtime() - since else 0L
            active = lines.lineAt(now)
            if (!moving) break
            val next = lines.getOrNull(active + 1) ?: break
            delay((next.startMs - now).coerceAtLeast(10L))
        }
    }
    return active
}

/** Keeps the [active] line at the same height and moves the text up one line at a time. */
@Composable
private fun FollowingLyrics(
    lines: List<LyricLine>,
    active: Int,
    style: TextStyle,
    lineSpacing: Dp,
    sidePadding: Dp,
    /** Where the active line sits, as a share of the height. */
    anchor: Float,
    /** Null: just a preview that can't be scrolled or tapped line by line. */
    onLineClick: ((LyricLine) -> Unit)?,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier) {
        val listState = remember(lines) { androidx.compose.foundation.lazy.LazyListState(active.coerceAtLeast(0)) }
        var following by remember(lines) { mutableStateOf(true) }
        val dragged by listState.interactionSource.collectIsDraggedAsState()

        LaunchedEffect(dragged, listState.isScrollInProgress) {
            if (dragged) following = false
            else if (!following && !listState.isScrollInProgress) {
                delay(RETURN_TO_SONG_MS)
                following = true
            }
        }
        LaunchedEffect(listState, active, following) {
            if (!following) return@LaunchedEffect
            val target = active.coerceAtLeast(0)
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
            if (item != null) listState.animateScrollBy(item.offset.toFloat(), tween(450, easing = FastOutSlowInEasing))
            else listState.animateScrollToItem(target)
        }

        LazyColumn(
            state = listState,
            userScrollEnabled = onLineClick != null,
            contentPadding = PaddingValues(top = maxHeight * anchor, bottom = maxHeight * (1f - anchor)),
            modifier = Modifier.fillMaxSize().fadingEdges()
        ) {
            itemsIndexed(lines) { index, line ->
                val color by animateColorAsState(
                    targetValue = MaterialTheme.colorScheme.onBackground.copy(
                        alpha = if (index == active) 1f else if (following) 0.32f else 0.6f
                    ),
                    animationSpec = tween(300),
                    label = "lyricLine"
                )
                Text(
                    line.text.ifEmpty { "♪" },
                    style = style,
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (onLineClick == null) Modifier
                            else Modifier.clickable(onClickLabel = "Play from here") {
                                following = true
                                onLineClick(line)
                            }
                        )
                        .padding(horizontal = sidePadding, vertical = lineSpacing)
                )
            }
        }
    }
}

/** Lines fade out at the top and bottom instead of being cut. */
private fun Modifier.fadingEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.82f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn
        )
    }

@Composable
private fun LyricsMessage(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(24.dp)
    )
}

@Composable
private fun LyricsControls(state: PlayerUiState, viewModel: PlayerViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val side = if (compact) 28.dp else 34.dp
    val main = if (compact) 48.dp else 64.dp
    fun tint(enabled: Boolean, on: Color, off: Color) = if (enabled) on else off.copy(alpha = 0.38f)
    val on = MaterialTheme.colorScheme.onSurface
    val off = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 28.dp)) {
        IconButton(onClick = viewModel::playPrevious, enabled = state.hasPrevious) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = tint(state.hasPrevious, on, off), modifier = Modifier.size(side))
        }
        FilledIconButton(
            onClick = viewModel::togglePlayPause,
            modifier = Modifier.size(main),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = WatermelonRed, contentColor = Color.White)
        ) {
            if (state.isBuffering) CircularProgressIndicator(Modifier.size(main / 2.4f), color = Color.White, strokeWidth = 3.dp)
            else Icon(
                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying) "Pause" else "Play",
                modifier = Modifier.size(main / 1.8f)
            )
        }
        IconButton(onClick = viewModel::playNext, enabled = state.hasNext) {
            Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = tint(state.hasNext, on, off), modifier = Modifier.size(side))
        }
    }
}

private var screenOnHolders = 0

/** The screen stays on while [on]. Counted, because two player screens overlap while one opens. */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        if (on) view.keepScreenOn = ++screenOnHolders > 0
        onDispose { if (on) view.keepScreenOn = --screenOnHolders > 0 }
    }
}
