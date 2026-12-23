package com.watermelon.app.ads

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watermelon.core.designsystem.ads.AdFree
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.feature.player.PlayerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private const val INTRO_SECONDS = 5

/**
 * Runs the ad-break schedule from [AdManager] while the app is on screen. A due break waits
 * for the next song (or shows right away when nothing is playing), then a short intro lets
 * the listener skip it — required for rewarded ads — before the video plays. Watching it
 * earns ad-free time like the "Go ad-free" videos.
 */
@Composable
fun AdBreakHost(
    activity: Activity,
    playerState: StateFlow<PlayerUiState>,
    pauseMusic: () -> Unit,
    resumeMusic: () -> Unit
) {
    val state by playerState.collectAsStateWithLifecycle()
    var due by remember { mutableStateOf(false) }
    var songWhenDue by remember { mutableStateOf("") }
    var showIntro by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    // Count only time the app is visible and resumed.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(1000)
                if (!due && !showIntro && AdManager.tick(1000)) {
                    songWhenDue = state.currentSongId
                    due = true
                }
            }
        }
    }

    // Show the break between songs: when the track changes, or immediately if not playing.
    LaunchedEffect(due, state.isPlaying, state.isBuffering, state.currentSongId) {
        if (!due) return@LaunchedEffect
        // Buffering is not "nothing playing": that would put the ad in the middle of a song.
        val betweenSongs = (!state.isPlaying && !state.isBuffering) || state.currentSongId != songWhenDue
        if (!betweenSongs) return@LaunchedEffect
        due = false
        if (AdManager.isAdReady() && !AdFree.isActive()) showIntro = true else AdManager.onBreakDone()
    }

    if (showIntro) {
        AdBreakIntro(
            onSkip = {
                showIntro = false
                AdManager.onBreakDone()
            },
            onStart = {
                showIntro = false
                // A song that is still loading counts: pause() holds it back until the video is over.
                val wasPlaying = state.isPlaying || state.isBuffering
                pauseMusic()
                AdManager.showAd(
                    activity,
                    onRewarded = { AdFree.onVideoRewarded(activity) },
                    onCompleted = {
                        AdManager.onBreakDone()
                        if (wasPlaying) resumeMusic()
                    }
                )
            }
        )
    }
}

@Composable
private fun AdBreakIntro(onSkip: () -> Unit, onStart: () -> Unit) {
    var secondsLeft by remember { mutableIntStateOf(INTRO_SECONDS) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        // Counts only on screen, so no video starts while the app is in the background.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (secondsLeft > 0) {
                delay(1000)
                secondsLeft--
                if (secondsLeft == 0) onStart()
            }
        }
    }
    Dialog(onDismissRequest = onSkip, properties = DialogProperties(dismissOnClickOutside = false)) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(24.dp)) {
                Text("Ad break", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(8.dp))
                Text(
                    "A short video starts in $secondsLeft s. Watch it to get ${AdFree.MINUTES_PER_VIDEO} minutes with no ads.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f)) { Text("Skip") }
                    Button(
                        onClick = onStart,
                        colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                        modifier = Modifier.weight(1f)
                    ) { Text("Watch now") }
                }
            }
        }
    }
}
