package com.watermelon.app.ads

import android.content.Context
import com.google.android.gms.ads.MobileAds
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.feature.player.AdSound
import com.watermelon.domain.model.SubscriptionPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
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
 * SDK setup, premium status and the in-app ad-break schedule.
 *
 * Breaks are counted in time spent with the app open (never in the background): the first
 * after 3 minutes, then every 5, 10, 5, 10… minutes. Premium users and anyone with ad-free
 * time left are skipped. [AdBreakHost] shows the break between songs.
 */
object AdManager {
    @Volatile
    var isPremium = false
        private set

    private var initialized = false
    private var isLoadingAd = false
    private var rewardedAd: RewardedInterstitialAd? = null

    private var usageMs = 0L
    private var breakIndex = 0

    /** Minutes of app use before break [index]: 3, then 5, 10, 5, 10… */
    fun breakIntervalMs(index: Int): Long = when {
        index == 0 -> 3
        index % 2 == 1 -> 5
        else -> 10
    } * 60_000L

    /** Adds [ms] of foreground use; true once the next break is due. */
    fun tick(ms: Long): Boolean {
        if (isPremium || com.watermelon.core.designsystem.ads.AdFree.isActive()) return false
        usageMs += ms
        return usageMs >= breakIntervalMs(breakIndex)
    }

    /** The break was shown or skipped: start counting toward the next one. */
    fun onBreakDone() {
        usageMs = 0L
        breakIndex++
    }

    fun isAdReady(): Boolean = rewardedAd != null

    fun init(context: Context, authRepository: AuthRepository) {
        com.watermelon.core.designsystem.ads.AdFree.init(context)
        // Once per app start: the activity can be created many times.
        if (initialized) return
        initialized = true
        MobileAds.initialize(context) {}
        AdSound.release(this)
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
        if (isPremium || isLoadingAd || rewardedAd != null) return
        isLoadingAd = true
        // Break videos play with sound (AdMob applies the mute setting at load time); other
        // ads in the app go back to muted as soon as this one has loaded.
        AdSound.hold(this)
        RewardedInterstitialAd.load(
            context.applicationContext,
            AdConfig.getRewardedInterstitialUnitId(),
            AdRequest.Builder().build(),
            object : RewardedInterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedInterstitialAd) {
                    AdSound.release(this@AdManager)
                    isLoadingAd = false
                    rewardedAd = ad.takeUnless { isPremium }
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    AdSound.release(this@AdManager)
                    isLoadingAd = false
                    Timber.w("Ad break video failed to load: ${error.message}")
                    rewardedAd = null
                }
            }
        )
    }

    fun showAd(activity: Activity, onRewarded: () -> Unit, onCompleted: () -> Unit) {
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
            ad.show(activity) { _ -> onRewarded() }
        } else {
            loadAd(activity)
            onCompleted()
        }
    }
}
