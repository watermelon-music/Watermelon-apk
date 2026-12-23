package com.watermelon.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import com.watermelon.core.designsystem.ads.AdFree
import com.watermelon.core.designsystem.theme.WatermelonRed
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * Top-bar button on Now Playing: shows the minutes left on an ad-free pass, or a gift icon
 * that opens the "watch 3 videos for 1 hour ad-free" sheet.
 */
@Composable
fun AdFreeButton(onClick: () -> Unit) {
    val until by AdFree.until.collectAsState()
    val active by AdFree.active.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    if (active) {
        val minutes = ((until - now).coerceAtLeast(0) / 60_000).toInt() + 1
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(WatermelonRed.copy(alpha = 0.16f))
                .clickable(onClickLabel = "Add more ad-free time", onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text("Ad-free ${minutes}m", style = MaterialTheme.typography.labelMedium, color = WatermelonRed)
        }
    } else {
        IconButton(onClick = onClick) {
            Icon(Icons.Filled.Redeem, contentDescription = "Go ad-free")
        }
    }
}

/**
 * Lets the listener opt in to rewarded videos, one at a time; each completed video adds
 * 10 ad-free minutes (3 videos = 30 minutes). Music pauses while a video plays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdFreeSheet(
    adUnitId: String,
    pauseMusic: () -> Boolean,
    resumeMusic: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val watched by AdFree.videosWatched.collectAsState()
    val active by AdFree.active.collectAsState()
    val until by AdFree.until.collectAsState()
    var ad by remember { mutableStateOf<RewardedInterstitialAd?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableStateOf(0) }

    // Opted-in videos play with sound (AdMob applies this when an ad loads); other ads in the
    // app go back to muted once the sheet closes.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val owner = Any()
        AdSound.hold(owner)
        onDispose { AdSound.release(owner) }
    }

    // Load the next video whenever none is ready.
    LaunchedEffect(ad, loadAttempt) {
        if (ad != null) return@LaunchedEffect
        loading = true
        loadFailed = false
        RewardedInterstitialAd.load(
            context, adUnitId, AdRequest.Builder().build(),
            object : RewardedInterstitialAdLoadCallback() {
                override fun onAdLoaded(loaded: RewardedInterstitialAd) {
                    ad = loaded
                    loading = false
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    Timber.w("Rewarded video failed to load: ${error.message}")
                    loading = false
                    loadFailed = true
                }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.Redeem, contentDescription = null, tint = WatermelonRed, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            val minutesLeft = ((until - System.currentTimeMillis()).coerceAtLeast(0) / 60_000).toInt() + 1
            Text(
                if (active) "Ad-free for $minutesLeft min" else "Go ad-free",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Every short video you watch gives you ${AdFree.MINUTES_PER_VIDEO} minutes with no ads anywhere in Watermelon. " +
                    "Watch ${AdFree.SUGGESTED_VIDEOS} for ${AdFree.SUGGESTED_VIDEOS * AdFree.MINUTES_PER_VIDEO} minutes. Your music pauses while a video plays.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            run {
                val inRun = watched.coerceAtMost(AdFree.SUGGESTED_VIDEOS)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(AdFree.SUGGESTED_VIDEOS) { i ->
                        Box(
                            Modifier
                                .size(width = 44.dp, height = 6.dp)
                                .clip(CircleShape)
                                .background(if (i < inRun) WatermelonRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f))
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("$inRun of ${AdFree.SUGGESTED_VIDEOS} watched · +${inRun * AdFree.MINUTES_PER_VIDEO} min", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        val activity = context.findActivity()
                        val ready = ad
                        if (activity == null || ready == null) {
                            loadAttempt++
                            return@Button
                        }
                        val wasPlaying = pauseMusic()
                        ready.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdDismissedFullScreenContent() {
                                ad = null
                                if (wasPlaying) resumeMusic()
                            }

                            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                                ad = null
                                if (wasPlaying) resumeMusic()
                            }
                        }
                        ready.show(activity) { reward ->
                            Timber.i("Rewarded video earned: ${reward.amount} ${reward.type}")
                            AdFree.onVideoRewarded(context)
                        }
                    },
                    enabled = ad != null || loadFailed,
                    colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    when {
                        ad != null -> Text("Watch a video · +${AdFree.MINUTES_PER_VIDEO} min")
                        loadFailed -> Text("No video available · Try again")
                        else -> {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(10.dp))
                            Text("Loading video…")
                        }
                    }
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
