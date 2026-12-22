package com.watermelon.app.ads

object AdConfig {
    // Production Ad Unit IDs — Watermelon App
    const val APP_ID = "ca-app-pub-2012618948788123~3494949497"

    // Rewarded Interstitial (audio ad breaks)
    const val REWARDED_INTERSTITIAL_PROD = "ca-app-pub-2012618948788123/2922772266"

    // Native & Banner (home, library, radio, search screen inline ads)
    const val NATIVE_PROD = "ca-app-pub-2012618948788123/8054753408"
    const val BANNER_PROD = "ca-app-pub-2012618948788123/8054753408"

    // Google's sample units: debug builds must never request real ads (AdMob counts that as invalid traffic).
    private const val REWARDED_INTERSTITIAL_TEST = "ca-app-pub-3940256099942544/5354046379"

    fun getRewardedInterstitialUnitId(): String =
        if (com.watermelon.app.BuildConfig.DEBUG) REWARDED_INTERSTITIAL_TEST else REWARDED_INTERSTITIAL_PROD
    fun getNativeUnitId(): String = NATIVE_PROD
    fun getBannerUnitId(): String = BANNER_PROD
}
