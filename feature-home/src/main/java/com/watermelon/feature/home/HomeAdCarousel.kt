package com.watermelon.feature.home

import android.view.LayoutInflater
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.*
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.gms.ads.nativead.MediaView
import com.watermelon.feature.player.PlayerViewModel
import timber.log.Timber

@Composable
fun HomeNativeVideoAd(
    isPremium: Boolean,
    adUnitId: String,
    playerViewModel: PlayerViewModel? = null,
    modifier: Modifier = Modifier
) {
    if (isPremium || com.watermelon.core.designsystem.ads.rememberAdFree()) return

    val context = LocalContext.current
    var nativeAdState by remember { mutableStateOf<NativeAd?>(null) }
    var adFailed by remember { mutableStateOf(false) }

    LaunchedEffect(adUnitId) {
        if (adFailed) return@LaunchedEffect
        val videoOptions = VideoOptions.Builder()
            .setStartMuted(true)
            .build()
            
        val adOptions = NativeAdOptions.Builder()
            .setVideoOptions(videoOptions)
            .build()
            
        val adLoader = AdLoader.Builder(context, adUnitId)
            .forNativeAd { nativeAd ->
                nativeAdState = nativeAd
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    adFailed = true
                    Timber.e("NativeAd failed to load: ${error.message}")
                }
            })
            .withNativeAdOptions(adOptions)
            .build()
            
        adLoader.loadAd(AdRequest.Builder().build())
    }

    DisposableEffect(nativeAdState) {
        onDispose {
            nativeAdState?.destroy()
        }
    }

    if (nativeAdState != null) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .wrapContentHeight(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1C)),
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
                    factory = { ctx ->
                        val nativeAdView = LayoutInflater.from(ctx).inflate(
                            ctx.resources.getIdentifier("native_ad_layout", "layout", ctx.packageName),
                            null
                        ) as NativeAdView
                        
                        populateNativeAdView(nativeAdState!!, nativeAdView)
                        
                        val videoController = nativeAdState!!.mediaContent?.videoController
                        if (videoController != null && videoController.hasVideoContent()) {
                            videoController.videoLifecycleCallbacks = object : VideoController.VideoLifecycleCallbacks() {
                                override fun onVideoPlay() {
                                    if (!videoController.isMuted) {
                                        playerViewModel?.pause()
                                    }
                                }
                                override fun onVideoMute(muted: Boolean) {
                                    if (!muted) {
                                        playerViewModel?.pause()
                                    }
                                }
                            }
                        }
                        nativeAdView
                    },
                    modifier = Modifier.fillMaxWidth().wrapContentHeight()
                )
            }
        }
    }
}

@Composable
fun HomeStandardBanner(
    isPremium: Boolean,
    adUnitId: String,
    modifier: Modifier = Modifier
) {
    if (isPremium || com.watermelon.core.designsystem.ads.rememberAdFree()) return

    val context = LocalContext.current
    var isLoaded by remember { mutableStateOf(false) }
    var adFailed by remember { mutableStateOf(false) }

    val adView = remember {
        com.google.android.gms.ads.AdView(context).apply {
            setAdSize(com.google.android.gms.ads.AdSize.BANNER)
            setAdUnitId(adUnitId)
        }
    }

    LaunchedEffect(adUnitId) {
        if (adFailed || isLoaded) return@LaunchedEffect
        adView.adListener = object : AdListener() {
            override fun onAdLoaded() {
                isLoaded = true
            }
            override fun onAdFailedToLoad(error: LoadAdError) {
                adFailed = true
                Timber.e("Banner failed to load: ${error.message}")
            }
        }
        adView.loadAd(AdRequest.Builder().build())
    }

    if (isLoaded) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                factory = { adView },
                modifier = Modifier.wrapContentSize()
            )
        }
    }
}

private fun populateNativeAdView(nativeAd: NativeAd, adView: NativeAdView) {
    val ctx = adView.context
    
    val headlineView = adView.findViewById<TextView>(ctx.resources.getIdentifier("ad_headline", "id", ctx.packageName))
    val bodyView = adView.findViewById<TextView>(ctx.resources.getIdentifier("ad_body", "id", ctx.packageName))
    val callToActionView = adView.findViewById<Button>(ctx.resources.getIdentifier("ad_call_to_action", "id", ctx.packageName))
    val iconView = adView.findViewById<ImageView>(ctx.resources.getIdentifier("ad_app_icon", "id", ctx.packageName))
    val mediaView = adView.findViewById<MediaView>(ctx.resources.getIdentifier("ad_media", "id", ctx.packageName))
    val advertiserView = adView.findViewById<TextView>(ctx.resources.getIdentifier("ad_advertiser", "id", ctx.packageName))

    adView.headlineView = headlineView
    adView.bodyView = bodyView
    adView.callToActionView = callToActionView
    adView.iconView = iconView
    adView.mediaView = mediaView
    adView.advertiserView = advertiserView

    headlineView?.text = nativeAd.headline
    
    if (nativeAd.body == null) {
        bodyView?.visibility = android.view.View.INVISIBLE
    } else {
        bodyView?.visibility = android.view.View.VISIBLE
        bodyView?.text = nativeAd.body
    }

    if (nativeAd.callToAction == null) {
        callToActionView?.visibility = android.view.View.INVISIBLE
    } else {
        callToActionView?.visibility = android.view.View.VISIBLE
        callToActionView?.text = nativeAd.callToAction
    }

    if (nativeAd.icon == null) {
        iconView?.visibility = android.view.View.GONE
    } else {
        iconView?.setImageDrawable(nativeAd.icon?.drawable)
        iconView?.visibility = android.view.View.VISIBLE
    }

    if (nativeAd.advertiser == null) {
        advertiserView?.visibility = android.view.View.INVISIBLE
    } else {
        advertiserView?.text = nativeAd.advertiser
        advertiserView?.visibility = android.view.View.VISIBLE
    }

    adView.setNativeAd(nativeAd)
}

@Composable
fun LibraryNativeAdCard(
    adUnitId: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var nativeAdState by remember { mutableStateOf<NativeAd?>(null) }
    var adFailed by remember { mutableStateOf(false) }

    LaunchedEffect(adUnitId) {
        if (adFailed) return@LaunchedEffect
        val adOptions = NativeAdOptions.Builder().build()
            
        val adLoader = AdLoader.Builder(context, adUnitId)
            .forNativeAd { nativeAd ->
                nativeAdState = nativeAd
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    adFailed = true
                    Timber.e("LibraryNativeAdCard failed: ${error.message}")
                }
            })
            .withNativeAdOptions(adOptions)
            .build()
            
        adLoader.loadAd(AdRequest.Builder().build())
    }

    DisposableEffect(nativeAdState) {
        onDispose {
            nativeAdState?.destroy()
        }
    }

    if (nativeAdState != null) {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1C)),
            elevation = CardDefaults.cardElevation(3.dp)
        ) {
            AndroidView(
                factory = { ctx ->
                    val nativeAdView = LayoutInflater.from(ctx).inflate(
                        ctx.resources.getIdentifier("native_ad_playlist_shape", "layout", ctx.packageName),
                        null
                    ) as NativeAdView
                    
                    populateNativeAdView(nativeAdState!!, nativeAdView)
                    nativeAdView
                },
                modifier = Modifier.fillMaxWidth().height(80.dp)
            )
        }
    }
}

