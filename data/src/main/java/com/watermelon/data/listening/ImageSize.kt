package com.watermelon.data.listening

import android.content.Context
import android.net.ConnectivityManager
import com.watermelon.domain.importer.ArtworkUrls

/** How sharp to fetch artist photos and covers: the screen's width, up to 4K on Wi-Fi, 1080 on mobile data. */
object ImageSize {
    fun targetPx(context: Context): Int {
        val screen = context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val metered = runCatching { cm?.isActiveNetworkMetered ?: true }.getOrDefault(true)
        val dataSaver = runCatching { cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED }.getOrDefault(false)
        val cap = when { dataSaver -> 720; metered -> 1080; else -> 2160 }
        return minOf(screen, cap).coerceAtLeast(480)
    }

    fun hiRes(context: Context, url: String?): String? = ArtworkUrls.hiRes(url, targetPx(context))
}
