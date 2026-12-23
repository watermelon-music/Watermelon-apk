package com.watermelon.feature.player

import com.google.android.gms.ads.MobileAds

/**
 * The one place that mutes ads. AdMob has a single mute for the whole app; everyone who needs
 * sound holds it, and ads are muted again only when nobody does.
 */
object AdSound {
    private val holders = HashSet<Any>()

    @Synchronized
    fun hold(owner: Any) {
        holders += owner
        MobileAds.setAppMuted(false)
    }

    @Synchronized
    fun release(owner: Any) {
        holders -= owner
        MobileAds.setAppMuted(holders.isEmpty())
    }
}
