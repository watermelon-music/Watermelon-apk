package com.watermelon.core.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.watermelon.core.designsystem.R
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.domain.model.PlaylistSource

/** Brand logo for an import source, or null for playlists made in the app. */
fun PlaylistSource.logoRes(): Int? = when (this) {
    PlaylistSource.SPOTIFY -> R.drawable.ic_logo_spotify
    PlaylistSource.YOUTUBE -> R.drawable.ic_logo_youtube
    PlaylistSource.YTMUSIC -> R.drawable.ic_logo_ytmusic
    PlaylistSource.JIOSAAVN -> R.drawable.ic_logo_jiosaavn
    else -> null
}

/**
 * Small round badge showing where a playlist came from (Spotify / YouTube / YouTube Music
 * logo, or a "people" icon for a Blend). Draws nothing for playlists created in the app.
 */
@Composable
fun PlaylistSourceBadge(source: PlaylistSource, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    if (source == PlaylistSource.CREATED) return
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val logo = source.logoRes()
        if (logo != null) {
            Image(painterResource(logo), contentDescription = "Imported from ${source.label}", modifier = Modifier.padding(2.dp))
        } else {
            Box(
                Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                val (icon, label) = when (source) {
                    PlaylistSource.SHARED -> Icons.Filled.QrCode2 to "Shared playlist"
                    PlaylistSource.PHONE -> Icons.Filled.PhoneAndroid to "From your phone"
                    else -> Icons.Filled.Groups to "Blend"
                }
                Icon(
                    icon,
                    contentDescription = label,
                    tint = Color.White,
                    modifier = Modifier.size(size * 0.62f)
                )
            }
        }
    }
}
