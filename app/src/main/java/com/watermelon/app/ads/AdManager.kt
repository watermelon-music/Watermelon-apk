package com.watermelon.app.ads

import android.content.Context
import com.google.android.gms.ads.MobileAds
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.model.SubscriptionPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import android.app.Activity
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback

/**
 * Lightweight AdManager — only handles SDK initialization and premium status.
 * No pop-ups, no interstitials, no playback interruption.
 * Ads are displayed as static banners embedded in the Home Screen UI.
 */
object AdManager {
    @Volatile
    var isPremium = false
        private set

    private var rewardedAd: RewardedInterstitialAd? = null

    private val _adBreakTriggered = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val adBreakTriggered = _adBreakTriggered.asSharedFlow()

    fun init(context: Context, authRepository: AuthRepository) {
        com.watermelon.core.designsystem.ads.AdFree.init(context)
        MobileAds.initialize(context) {}
        MobileAds.setAppMuted(true)
        Timber.d("AdManager: Mobile Ads SDK initialized and muted by default")

        CoroutineScope(Dispatchers.Main).launch {
            authRepository.getCurrentUser().collectLatest { user ->
                val premium = user?.plan != null && user.plan != SubscriptionPlan.FREE
                isPremium = premium
                Timber.d("AdManager: Premium status = $isPremium")
                if (!isPremium) {
                    loadAd(context)
                } else {
                    rewardedAd = null // Destroy ad and free memory
                }
            }
        }
    }

    private fun loadAd(context: Context) {
        if (isPremium) return
        RewardedInterstitialAd.load(
            context,
            AdConfig.getRewardedInterstitialUnitId(),
            AdRequest.Builder().build(),
            object : RewardedInterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedInterstitialAd) {
                    rewardedAd = ad
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    rewardedAd = null
                }
            }
        )
    }

    fun triggerAdBreak() {
        if (isPremium || com.watermelon.core.designsystem.ads.AdFree.isActive()) return
        _adBreakTriggered.tryEmit(Unit)
    }

    fun showAd(activity: Activity, onCompleted: () -> Unit) {
        if (isPremium) {
            onCompleted()
            return
        }
        val ad = rewardedAd
        if (ad != null) {
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    rewardedAd = null
                    loadAd(activity)
                    onCompleted()
                }
                override fun onAdFailedToShowFullScreenContent(e: AdError) {
                    rewardedAd = null
                    loadAd(activity)
                    onCompleted()
                }
            }
            ad.show(activity) { _ ->
                // User earned reward
            }
        } else {
            loadAd(activity)
            onCompleted()
        }
    }
}
