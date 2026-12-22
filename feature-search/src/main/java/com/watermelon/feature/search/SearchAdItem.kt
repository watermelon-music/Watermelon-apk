package com.watermelon.feature.search

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView

/**
 * An inline Native Ad styled to look exactly like a search result song item.
 * Displays between the 3rd and 4th search results.
 */
@Composable
fun SearchAdItem(
    isPremium: Boolean,
    adUnitId: String,
    modifier: Modifier = Modifier
) {
    if (isPremium || com.watermelon.core.designsystem.ads.rememberAdFree()) return

    val context = LocalContext.current
    var loadedAd by remember { mutableStateOf<NativeAd?>(null) }
    var adFailed by remember { mutableStateOf(false) }

    LaunchedEffect(adUnitId) {
        if (adFailed) return@LaunchedEffect
        try {
            val adLoader = AdLoader.Builder(context, adUnitId)
                .forNativeAd { nativeAd ->
                    loadedAd = nativeAd
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        adFailed = true
                        Log.e("SearchAdItem", "Failed to load: ${error.message}")
                    }
                })
                .build()

            adLoader.loadAd(AdRequest.Builder().build())
        } catch (e: Exception) {
            adFailed = true
            Log.e("SearchAdItem", "Error initializing loader", e)
        }
    }

    DisposableEffect(loadedAd) {
        onDispose {
            loadedAd?.destroy()
        }
    }

    val ad = loadedAd ?: return

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        AndroidView(
            factory = { ctx ->
                val nativeAdView = NativeAdView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }

                val container = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    // Match padding of SearchResultItem (16dp)
                    setPadding(32, 32, 32, 32)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }

                // 1. Icon (left, same shape & size as cover image: 56dp = 168px)
                val iconView = ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(140, 140).apply {
                        rightMargin = 32
                    }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    // Clip corners to match cover image
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, 28f)
                        }
                    }
                }
                container.addView(iconView)

                // 2. Texts (middle)
                val textLayout = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }

                val headlineView = TextView(ctx).apply {
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 15f
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxLines = 1
                }
                textLayout.addView(headlineView)

                val bodyView = TextView(ctx).apply {
                    setTextColor(0xFF9E9E9E.toInt())
                    textSize = 13f
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxLines = 1
                    setPadding(0, 4, 0, 0)
                }
                textLayout.addView(bodyView)

                container.addView(textLayout)

                // 3. AD Badge button (right, matches shape/size of play/more button)
                val adBadge = TextView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        leftMargin = 16
                    }
                    text = "AD"
                    setTextColor(0xFF1DB954.toInt()) // Spotify green look
                    textSize = 10f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setBackgroundResource(android.R.drawable.dialog_holo_dark_frame)
                    setPadding(16, 8, 16, 8)
                }
                container.addView(adBadge)

                nativeAdView.addView(container)
                nativeAdView.headlineView = headlineView
                nativeAdView.bodyView = bodyView
                nativeAdView.iconView = iconView
                nativeAdView.callToActionView = container // clicking anywhere or badge triggers CTA

                nativeAdView
            },
            update = { view ->
                val headlineView = view.headlineView as? TextView
                val bodyView = view.bodyView as? TextView
                val iconImageView = view.iconView as? ImageView

                headlineView?.text = ad.headline
                bodyView?.text = ad.body ?: "Sponsored"

                if (ad.icon != null) {
                    iconImageView?.setImageDrawable(ad.icon?.drawable)
                    iconImageView?.visibility = View.VISIBLE
                } else {
                    // Fallback to placeholder/app icon
                    iconImageView?.setImageResource(com.watermelon.core.designsystem.R.drawable.app_logo)
                    iconImageView?.visibility = View.VISIBLE
                }

                view.setNativeAd(ad)
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
