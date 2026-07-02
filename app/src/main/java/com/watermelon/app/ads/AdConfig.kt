package com.watermelon.app.ads

object AdConfig {
    // Production Ad Unit IDs — Watermelon App
    const val APP_ID = "ca-app-pub-2012618948788123~3494949497"

    // Rewarded Interstitial (audio ad breaks)
    const val REWARDED_INTERSTITIAL_PROD = "ca-app-pub-2012618948788123/2922772266"

    // Native & Banner (home, library, radio, search screen inline ads)
    const val NATIVE_PROD = "ca-app-pub-2012618948788123/8054753408"
    const val BANNER_PROD = "ca-app-pub-2012618948788123/8054753408"

    fun getRewardedInterstitialUnitId(): String = REWARDED_INTERSTITIAL_PROD
    fun getNativeUnitId(): String = NATIVE_PROD
    fun getBannerUnitId(): String = BANNER_PROD
}
