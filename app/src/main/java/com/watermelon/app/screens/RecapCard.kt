package com.watermelon.app.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Animated "Your Recap" card (Profile and Radio): moving watermelon-coloured light, a slowly
 * spinning logo and two actions, Play your Recap and Listening stats.
 */
@Composable
fun RecapCard(onOpenRecap: () -> Unit, onOpenStats: (() -> Unit)?, modifier: Modifier = Modifier) {
    // Outside 1 Dec – 1 Jan the Recap is hidden; where stats are offered, a small stats card stays.
    if (!RecapViewModel.isRecapSeason()) {
        onOpenStats?.let { StatsOnlyCard(it, modifier) }
        return
    }
    val newYear = RecapViewModel.isNewYearsDay()
    val t = rememberInfiniteTransition(label = "recapCard")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "spin")
    val beat by t.animateFloat(1f, 1.06f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "beat")
    val year = RecapViewModel.recapYear()

    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).clickable(onClickLabel = "Open your Recap", onClick = onOpenRecap)
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.linearGradient(listOf(Color(0xFFB3123A), Color(0xFF5A0A24), Color(0xFF0E4A2C)),
                start = Offset(size.width * drift * 0.4f, 0f), end = Offset(size.width, size.height)))
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFF5C8A).copy(alpha = 0.55f), Color.Transparent),
                center = Offset(size.width * (0.2f + 0.6f * drift), size.height * 0.1f), radius = size.height * 1.1f),
                radius = size.height * 1.1f, center = Offset(size.width * (0.2f + 0.6f * drift), size.height * 0.1f))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2FBF71).copy(alpha = 0.45f), Color.Transparent),
                center = Offset(size.width * (0.95f - 0.4f * drift), size.height), radius = size.height),
                radius = size.height, center = Offset(size.width * (0.95f - 0.4f * drift), size.height))
            // Seed dots
            val dot = Color.Black.copy(alpha = 0.18f)
            for (i in 0 until 7) {
                val x = size.width * (0.55f + 0.06f * i) ; val y = size.height * (0.25f + 0.09f * ((i * 3) % 5))
                drawCircle(dot, radius = 5f, center = Offset(x, y))
            }
        }
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painterResource(com.watermelon.core.designsystem.R.drawable.app_logo), null,
                    Modifier.size(52.dp).scale(beat).rotate(spin).clip(CircleShape).background(Color.White)
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("WATERMELON RECAP", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    if (newYear) Text("Happy New Year! 🎉", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Your $year in music", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Top artists, top songs, minutes, your listening personality and more, made on your phone.",
                color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(Icons.Default.PlayArrow, "Play your Recap", Color.White, Color.Black, Modifier.weight(1.2f), onOpenRecap)
                onOpenStats?.let { Pill(Icons.Default.BarChart, "Stats", Color.White.copy(alpha = 0.18f), Color.White, Modifier.weight(0.8f), it) }
            }
        }
    }
}

@Composable
private fun Pill(icon: ImageVector, label: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun StatsOnlyCard(onOpenStats: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface)
            .clickable(onClickLabel = "Open listening stats", onClick = onOpenStats).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFFFF4F6D), Color(0xFFB3123A)))),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.BarChart, null, tint = Color.White) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Your listening", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text("Minutes, top songs and artists, your rhythm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
