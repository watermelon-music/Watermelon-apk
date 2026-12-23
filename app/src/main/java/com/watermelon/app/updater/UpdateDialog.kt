package com.watermelon.app.updater

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonSpacing

/**
 * "Update available" pop-up: version, readable release notes, and a download progress bar
 * that replaces the buttons while the APK downloads.
 */
@Composable
fun UpdateDialog(
    info: AppUpdater.UpdateInfo,
    currentVersion: String,
    state: UpdateController.State.Known,
    required: Boolean,
    onUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onLater: () -> Unit
) {
    // [required]: the developer needs everyone on this version, so there is no "Later".
    Dialog(onDismissRequest = { if (!required) onLater() }) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth()
        ) {
            // Painted header: a watermelon farm scene (one of two, picked per version),
            // faded to dark at the bottom so the title stays readable.
            val art = if (info.version.hashCode() % 2 == 0) com.watermelon.app.R.drawable.update_bg_field
                      else com.watermelon.app.R.drawable.update_bg_stand
            Box(Modifier.fillMaxWidth().height(200.dp)) {
                Image(
                    painter = painterResource(art),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to Color.Black.copy(alpha = 0.10f),
                            1f to Color.Black.copy(alpha = 0.78f)
                        )
                    )
                )
                Row(
                    Modifier.align(Alignment.BottomStart).padding(horizontal = WatermelonSpacing.lg, vertical = WatermelonSpacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(com.watermelon.core.designsystem.R.drawable.app_logo),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            if (required) "Update needed" else "Update available",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Box(
                            Modifier
                                .padding(top = 4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.18f))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                "v${currentVersion.removePrefix("v")}  →  ${info.version}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                }
            }

            Column(Modifier.padding(WatermelonSpacing.lg)) {
                val notes = releaseNotes(info.changelog)
                if (notes.isNotEmpty()) {
                    Text("What's new", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                    Spacer(Modifier.height(WatermelonSpacing.sm))
                    Column(
                        Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        notes.forEach { line ->
                            Row {
                                Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(WatermelonRed))
                                Spacer(Modifier.width(10.dp))
                                Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(WatermelonSpacing.lg))
                }

                if (required) {
                    Text("This version no longer works. Please update to keep listening.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(WatermelonSpacing.md))
                }
                if (state is UpdateController.State.Failed) {
                    Text("The download didn't finish. Check your connection and try again.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(WatermelonSpacing.md))
                }
                if (state is UpdateController.State.Downloading) {
                    val pct = state.percent
                    Text("Downloading in the background… $pct%", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(WatermelonSpacing.sm))
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        color = WatermelonRed,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50))
                    )
                    Spacer(Modifier.height(WatermelonSpacing.md))
                    if (!required) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onCancelDownload, modifier = Modifier.weight(1f).height(48.dp)) { Text("Cancel") }
                        Button(
                            onClick = onLater,
                            colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("Hide") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!required) OutlinedButton(onClick = onLater, modifier = Modifier.weight(1f).height(48.dp)) { Text("Later") }
                        Button(
                            onClick = onUpdate,
                            colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text(
                            when (state) {
                                is UpdateController.State.Ready -> "Install now"
                                is UpdateController.State.Failed -> "Try again"
                                else -> "Update now"
                            }
                        ) }
                    }
                }
            }
        }
    }
}

/** GitHub release body (markdown) → short plain bullet lines. */
fun releaseNotes(markdown: String, max: Int = 8): List<String> =
    markdown.lines()
        .map { it.trim().trimStart('#', '-', '*', '+', ' ').replace("**", "").replace("`", "").trim() }
        .filter { it.isNotBlank() && !it.startsWith("Full Changelog", ignoreCase = true) && !it.startsWith("http") }
        .take(max)
