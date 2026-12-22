package com.watermelon.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.util.Log
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlinx.coroutines.delay

/**
 * A banner ad displayed on the Now Playing screen that auto-dismisses after [displaySeconds] seconds.
 * Re-triggers whenever [songId] changes.
 */
@Composable
fun PlayerBannerAd(
    isPremium: Boolean,
    adUnitId: String,
    songId: String,
    modifier: Modifier = Modifier,
    displaySeconds: Int = 8
) {
    if (isPremium || com.watermelon.core.designsystem.ads.rememberAdFree() || songId.isBlank()) return

    val context = androidx.compose.ui.platform.LocalContext.current
    var isLoaded by remember(songId) { mutableStateOf(false) }
    var adFailed by remember(songId) { mutableStateOf(false) }
    var visible by remember(songId) { mutableStateOf(true) }

    val adView = remember(songId) {
        AdView(context).apply {
            setAdSize(AdSize.BANNER)
            this.adUnitId = adUnitId
        }
    }

    LaunchedEffect(songId) {
        adView.adListener = object : AdListener() {
            override fun onAdLoaded() {
                isLoaded = true
                Log.d("PlayerBannerAd", "Ad loaded successfully")
            }
            override fun onAdFailedToLoad(error: LoadAdError) {
                adFailed = true
                Log.e("PlayerBannerAd", "Failed to load: ${error.message}")
            }
        }
        adView.loadAd(AdRequest.Builder().build())
    }

    LaunchedEffect(isLoaded, songId) {
        if (isLoaded) {
            delay(displaySeconds * 1000L)
            visible = false
        }
    }

    AnimatedVisibility(
        visible = visible && isLoaded && !adFailed,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E20)),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { adView },
                    modifier = Modifier.wrapContentSize()
                )
            }
        }
    }
}
