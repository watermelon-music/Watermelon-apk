package com.watermelon.feature.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.watermelon.core.designsystem.component.logoRes
import com.watermelon.core.designsystem.component.pressable
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.core.designsystem.theme.WatermelonSpacing
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.PlaylistSource

private val importSources = listOf(PlaylistSource.SPOTIFY, PlaylistSource.YOUTUBE, PlaylistSource.YTMUSIC, PlaylistSource.JIOSAAVN)

/** "+" menu: Blend · Create playlist · Import playlist. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPlaylistSheet(
    createdCount: Int,
    onBlend: () -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit,
    onScan: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = WatermelonSpacing.md)) {
            Text(
                "New playlist",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(horizontal = WatermelonSpacing.lg, vertical = WatermelonSpacing.sm)
            )
            val limitText = "$createdCount of ${PlaylistSource.CREATED_LIMIT} used"
            SheetOption(
                icon = Icons.Filled.Groups,
                title = "Blend",
                subtitle = "Mix your taste with a friend's · $limitText",
                onClick = onBlend
            )
            SheetOption(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                title = "Create playlist",
                subtitle = "Start an empty playlist · $limitText",
                onClick = onCreate
            )
            SheetOption(
                icon = Icons.Filled.Link,
                title = "Import playlist",
                subtitle = "Unlimited · Spotify, YouTube, YouTube Music, JioSaavn",
                onClick = onImport,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        importSources.forEach { src ->
                            src.logoRes()?.let { Image(painterResource(it), contentDescription = src.label, modifier = Modifier.size(20.dp)) }
                        }
                    }
                }
            )
            SheetOption(
                icon = Icons.Filled.QrCodeScanner,
                title = "Scan QR code",
                subtitle = "Add a friend's playlist or Blend · unlimited",
                onClick = onScan
            )
        }
    }
}

@Composable
private fun SheetOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(horizontal = WatermelonSpacing.lg, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription = null, tint = WatermelonRed) }
        Spacer(Modifier.width(WatermelonSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** Import: source logos, paste field with live link detection, and the Import action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportPlaylistSheet(
    text: String,
    onTextChange: (String) -> Unit,
    isImporting: Boolean,
    onImport: () -> Unit,
    onPickPhoneSongs: () -> Unit,
    onPickPhonePlaylistFile: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val detected = remember(text) { PlaylistLinks.detectSource(text) }
    ModalBottomSheet(
        onDismissRequest = { if (!isImporting) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = WatermelonSpacing.lg).padding(bottom = WatermelonSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            Text("Import playlist", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))

            // Source logos; the one matching the pasted link lights up.
            Row(
                horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm),
                modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())
            ) {
                importSources.forEach { src ->
                    val active = detected == src
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .border(
                                BorderStroke(1.dp, if (active) WatermelonRed else MaterialTheme.colorScheme.outlineVariant),
                                RoundedCornerShape(50)
                            )
                            .background(if (active) WatermelonRed.copy(alpha = 0.12f) else Color.Transparent)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        src.logoRes()?.let { Image(painterResource(it), contentDescription = null, modifier = Modifier.size(18.dp)) }
                        Spacer(Modifier.width(6.dp))
                        Text(src.label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            OutlinedTextField(colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(), 
                value = text,
                onValueChange = onTextChange,
                placeholder = { Text("Paste a playlist, album or song link") },
                singleLine = true,
                enabled = !isImporting,
                isError = text.isNotBlank() && detected == null,
                trailingIcon = {
                    IconButton(onClick = { clipboard.getText()?.text?.let(onTextChange) }) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            AnimatedContent(targetState = Triple(isImporting, text.isBlank(), detected), label = "importStatus") { (importing, blank, src) ->
                when {
                    importing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = WatermelonRed)
                        Spacer(Modifier.width(WatermelonSpacing.sm))
                        Text("Importing… big playlists take a few seconds", style = MaterialTheme.typography.bodySmall)
                    }
                    blank -> Text(
                        "Spotify: public playlists, up to 100 songs · YouTube, YouTube Music & JioSaavn: up to 1000 songs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    src != null -> StatusLine(Icons.Filled.CheckCircle, "${src.label} link detected", Color(0xFF22C55E))
                    else -> StatusLine(Icons.Filled.ErrorOutline, "Not a Spotify, YouTube, YouTube Music or JioSaavn link", MaterialTheme.colorScheme.error)
                }
            }

            Button(
                onClick = onImport,
                enabled = detected != null && !isImporting,
                colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text(if (detected != null) "Import from ${detected.label}" else "Import") }

            // ── From the phone's own files ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "or from your phone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = WatermelonSpacing.sm)
                )
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(WatermelonSpacing.sm)) {
                PhoneImportTile(
                    icon = Icons.Filled.LibraryMusic,
                    title = "Pick songs",
                    subtitle = "Audio files",
                    enabled = !isImporting,
                    onClick = onPickPhoneSongs,
                    modifier = Modifier.weight(1f)
                )
                PhoneImportTile(
                    icon = Icons.Filled.Description,
                    title = "Playlist file",
                    subtitle = ".m3u · .m3u8 · .pls",
                    enabled = !isImporting,
                    onClick = onPickPhonePlaylistFile,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "Stays on this phone and isn't uploaded. Songs not on the phone are matched online.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PhoneImportTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Blend: share an invite link, or paste a friend's link to create the Blend. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlendSheet(
    joinText: String,
    onJoinTextChange: (String) -> Unit,
    isBlending: Boolean,
    onShareInvite: () -> Unit,
    onJoin: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val valid = remember(joinText) {
        PlaylistLinks.blendPartnerId(joinText) != null || com.watermelon.domain.importer.Usernames.looksLikeUsername(joinText)
    }
    ModalBottomSheet(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, 
        onDismissRequest = { if (!isBlending) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = WatermelonSpacing.lg).padding(bottom = WatermelonSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(WatermelonSpacing.md)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(WatermelonRed), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Groups, contentDescription = null, tint = Color.White)
                }
                Spacer(Modifier.width(WatermelonSpacing.md))
                Column {
                    Text("Blend", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
                    Text(
                        "One playlist from your favorites and a friend's",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedButton(colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary), border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)), onClick = onShareInvite, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(Modifier.width(WatermelonSpacing.sm))
                Text("Invite a friend")
            }

            HorizontalDivider()
            Text("Blend with a friend", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            OutlinedTextField(colors = com.watermelon.core.designsystem.component.watermelonTextFieldColors(), 
                value = joinText,
                onValueChange = onJoinTextChange,
                placeholder = { Text("Friend's username or Blend link") },
                singleLine = true,
                enabled = !isBlending,
                isError = joinText.isNotBlank() && !valid,
                trailingIcon = {
                    IconButton(onClick = { clipboard.getText()?.text?.let(onJoinTextChange) }) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = onJoin,
                enabled = valid && !isBlending,
                colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (isBlending) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(WatermelonSpacing.sm))
                    Text("Mixing your music…")
                } else {
                    Text("Create Blend")
                }
            }
        }
    }
}

@Composable
private fun StatusLine(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}
