package com.watermelon.app.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.watermelon.domain.model.ProfileStats
import com.watermelon.domain.model.User
import com.watermelon.core.designsystem.theme.WatermelonRed
import kotlinx.coroutines.launch
import java.security.MessageDigest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onBack: () -> Unit = {},
    onLogout: () -> Unit = {},
    onOpenRecap: () -> Unit = {},
    onOpenStats: () -> Unit = {}
) {
    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    val isLoggedOut by viewModel.isLoggedOut.collectAsState()
    LaunchedEffect(isLoggedOut) {
        if (isLoggedOut) {
            onLogout()
        }
    }

    val user by viewModel.user.collectAsState()
    val stats by viewModel.profileStats.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val editState by viewModel.editState.collectAsState()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var showEditSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    if (showDeleteDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Account", fontWeight = FontWeight.Bold) },
            text = { Text("Are you absolutely sure you want to delete your account? This action is permanent and cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteAccount()
                        onLogout()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showEditSheet) {
        ModalBottomSheet(
            onDismissRequest = { showEditSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            val context = LocalContext.current
            EditProfileSheet(
                editState = editState,
                user = user,
                onDisplayNameChange = viewModel::setDisplayName,
                onUsernameChange = viewModel::setUsername,
                onAvatarSelected = { seed -> viewModel.updateAvatar(seed) },
                onAvatarUrlSelected = { url -> viewModel.setAvatarUrl(url) },
                onGmailPhotoRequested = {
                    val url = viewModel.getGooglePhotoUrl()
                    if (!url.isNullOrBlank()) {
                        viewModel.setAvatarUrl(url)
                    } else {
                        Toast.makeText(context, "No Gmail photo found for this account", Toast.LENGTH_SHORT).show()
                    }
                },
                onPhotoCropped = { bmp, rect -> viewModel.uploadPhoto(bmp, rect) },
                onSave = {
                    // Close only once it's saved, so a failure stays visible.
                    viewModel.saveProfile {
                        scope.launch { sheetState.hide() }.invokeOnCompletion { showEditSheet = false }
                    }
                },
                onDismiss = {
                    scope.launch { sheetState.hide() }.invokeOnCompletion { showEditSheet = false }
                }
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Profile", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("Back", color = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.toggleEdit()
                        showEditSheet = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit profile")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            // Profile Hero — ONLY Avatar, Display Name, and Rank Tier (No email/username)
            ProfileHero(user = user, stats = stats, isLoading = isLoading) {
                viewModel.toggleEdit()
                showEditSheet = true
            }

            Spacer(modifier = Modifier.height(20.dp))
            // Recap + stats, worked out on the phone from your own listening.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.weight(1.4f).clip(RoundedCornerShape(20.dp))
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFB3123A), Color(0xFF1E7A46))))
                        .clickable(onClick = onOpenRecap).padding(16.dp)
                ) {
                    Text("Your ${RecapViewModel.recapYear()} Recap", color = Color.White, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
                    Text("Your year in music", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClick = onOpenStats).padding(16.dp)
                ) {
                    Text("Listening stats", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("This week", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Combined Stats & Level Progress card
            if (stats != null) {
                StatsAndProgressCard(stats = stats!!, calculateProgress = viewModel::calculateLevelProgress)
            }

            Spacer(modifier = Modifier.height(40.dp))



            Spacer(modifier = Modifier.height(120.dp))
        }
    }
}

private fun getProfileRingColor(level: Int): Pair<Color, Boolean> {
    return when {
        level in 1..10 -> Pair(Color(0xFF7A0000), false)
        level in 11..20 -> Pair(Color(0xFFA00014), true)
        level in 21..30 -> Pair(Color(0xFFB0005A), true)
        level in 31..40 -> Pair(Color(0xFF6A00B8), true)
        level in 41..50 -> Pair(Color(0xFF4A00FF), true)
        level in 51..60 -> Pair(Color(0xFF005DFF), true)
        level in 61..70 -> Pair(Color(0xFF00A8C6), true)
        level in 71..80 -> Pair(Color(0xFF00C853), true)
        level in 81..90 -> Pair(Color(0xFF64DD17), true)
        level in 91..95 -> Pair(Color(0xFFFF6D00), true)
        level in 96..99 -> Pair(Color(0xFFFFC400), true)
        else -> Pair(Color(0xFFFFD700), true)
    }
}

private fun getRankForLevel(level: Int): String {
    return when {
        level <= 10 -> "🌱 Seed Listener"
        level <= 20 -> "🌿 Sprout Wave"
        level <= 30 -> "🌊 Pulse Rider"
        level <= 40 -> "🌀 Echo Drift"
        level <= 50 -> "🎵 Resonance"
        level <= 60 -> "🎧 Vinyl Hunter"
        level <= 70 -> "🎶 Frequency Soul"
        level <= 80 -> "🔵 NovaBeat"
        level <= 90 -> "🎼 Harmonic Flow"
        level <= 99 -> "🔥 Reverb X"
        else -> "👑 Spectrum Lord"
    }
}

@Composable
private fun ProfileHero(user: User?, stats: ProfileStats?, isLoading: Boolean, onAvatarClick: () -> Unit) {
    val level = stats?.xpLevel ?: 1
    val (ringColor, isGlow) = getProfileRingColor(level)
    val rank = getRankForLevel(level)
    val rankColor = getLevelColor(level)
    
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(110.dp)
                    .clip(CircleShape)
                    .border(
                        4.5.dp, 
                        if (isGlow) Brush.radialGradient(listOf(Color.White, ringColor, ringColor.copy(alpha=0.5f))) 
                        else Brush.sweepGradient(listOf(ringColor, ringColor.copy(alpha=0.7f), ringColor)), 
                        CircleShape
                    )
                    .clickable { onAvatarClick() },
                contentAlignment = Alignment.Center
            ) {
                val context = LocalContext.current
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(user?.avatarUrl)
                        .crossfade(300)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build(),
                    contentDescription = "Profile photo",
                    modifier = Modifier.size(96.dp).clip(CircleShape),
                    contentScale = ContentScale.Crop
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(WatermelonRed)
                    .clickable { onAvatarClick() }
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PhotoCamera, contentDescription = "Change photo", modifier = Modifier.size(16.dp), tint = Color.White)
            }
        }
        
        Spacer(modifier = Modifier.width(20.dp))
        
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Column(horizontalAlignment = Alignment.Start) {
                Text(
                    text = user?.displayName ?: user?.username ?: "User",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                
                Text(
                    text = "@${user?.username ?: "user"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                Spacer(modifier = Modifier.height(4.dp))
                
                // Show current Plan
                val planName = user?.plan?.name?.replace("_", " ") ?: "FREE"
                val isPremium = planName != "FREE"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isPremium) Icons.Default.WorkspacePremium else Icons.Default.CheckCircle,
                        contentDescription = "Plan",
                        tint = if (isPremium) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = planName,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isPremium) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(rankColor.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = rank, 
                        fontSize = 12.sp, 
                        fontWeight = FontWeight.Bold, 
                        color = rankColor
                    )
                }
            }
        }
    }
}

// ── Combined Stats and Level Progress section ────────────────
@Composable
private fun StatsAndProgressCard(
    stats: ProfileStats,
    calculateProgress: (Long, Int) -> Float
) {
    val progress by animateFloatAsState(
        targetValue = calculateProgress(stats.xpTotal, stats.xpLevel),
        animationSpec = tween(800),
        label = "xp_progress"
    )
    val base = if (stats.xpLevel <= 1) 0L else (stats.xpLevel.toLong() * stats.xpLevel.toLong() * 100L)
    val next = ((stats.xpLevel + 1).toLong() * (stats.xpLevel + 1).toLong() * 100L)
    val into = stats.xpTotal - base
    val need = next - base

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = "Level ${stats.xpLevel}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "$into / $need XP",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Color(0xFF222222))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFFFF6F61), Color(0xFFFF9A9E))
                        )
                    )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${(progress * 100).toInt()}% to Level ${stats.xpLevel + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Total song played 🎼 ${stats.songsPlayed}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun StatCard(modifier: Modifier = Modifier, emoji: String, value: String, label: String) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF111111))
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = emoji, fontSize = 24.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}

// ── Edit Profile Sheet ─────────────────────────────────────
@Composable
private fun EditProfileSheet(
    editState: EditState,
    user: User?,
    onDisplayNameChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onAvatarSelected: (String) -> Unit,
    onAvatarUrlSelected: (String) -> Unit = {},
    onGmailPhotoRequested: () -> Unit = {},
    onPhotoCropped: (android.graphics.Bitmap, android.graphics.Rect) -> Unit = { b, _ -> b.recycle() },
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedSeed by remember { mutableStateOf(user?.username ?: "user") }
    var selectedStyle by remember { mutableStateOf("toon-head") }
    var showRandomStyles by remember { mutableStateOf(false) }
    val styles = listOf("toon-head" to "Toon", "adventurer" to "Adventurer", "open-peeps" to "Peeps", "bottts" to "Robot", "fun-emoji" to "Emoji")
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Edit Profile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(24.dp))
        
        // Picked photo waiting in the crop screen.
        var cropUri by remember { mutableStateOf<android.net.Uri?>(null) }
        cropUri?.let { uri ->
            AvatarCropDialog(
                uri = uri,
                onCancel = { cropUri = null },
                onUpload = { bmp, rect -> cropUri = null; onPhotoCropped(bmp, rect) }
            )
        }
        val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
        ) { uri -> if (uri != null) cropUri = uri }
        fun pickPhoto() = photoPicker.launch(
            androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)
        )

        // Avatar Preview Centered: tap it to choose a photo
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(100.dp).clip(CircleShape).clickable(enabled = !editState.isUploadingPhoto, onClickLabel = "Choose a photo") { pickPhoto() }) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(editState.avatarUrl.ifBlank { "https://api.dicebear.com/10.x/$selectedStyle/svg?seed=$selectedSeed" })
                .crossfade(300)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .build(),
            contentDescription = "Avatar preview",
            modifier = Modifier
                .size(100.dp)
                .clip(CircleShape)
                .border(2.dp, WatermelonRed, CircleShape)
        )
            if (editState.isUploadingPhoto) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp, color = Color.White)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { pickPhoto() },
            enabled = !editState.isUploadingPhoto,
            colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed)
        ) {
            Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (editState.isUploadingPhoto) "Uploading…" else "Upload your photo")
        }
        
        Spacer(modifier = Modifier.height(16.dp))
        
        // Avatar source buttons (Gravatar, Google/Github, Random)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    showRandomStyles = false
                    val email = user?.email ?: ""
                    if (email.isNotBlank()) {
                        val digest = MessageDigest.getInstance("MD5")
                        digest.update(email.trim().lowercase().toByteArray())
                        val hash = digest.digest().joinToString("") { String.format("%02x", it) }
                        onAvatarUrlSelected("https://www.gravatar.com/avatar/$hash?d=identicon")
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("Gravatar", style = MaterialTheme.typography.labelMedium) }
            
            TextButton(
                onClick = { 
                    showRandomStyles = false
                    onGmailPhotoRequested() 
                },
                modifier = Modifier.weight(1.2f)
            ) { Text("Provider Photo", color = Color(0xFF4285F4), style = MaterialTheme.typography.labelMedium) }
            
            TextButton(
                onClick = {
                    showRandomStyles = !showRandomStyles
                    if (showRandomStyles) {
                        selectedSeed = System.currentTimeMillis().toString()
                        onAvatarSelected("https://api.dicebear.com/10.x/$selectedStyle/svg?seed=$selectedSeed")
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("Random", style = MaterialTheme.typography.labelMedium) }
        }

        // Random Styles (only visible if Random is active)
        if (showRandomStyles) {
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(styles) { (style, label) ->
                    val isSelected = selectedStyle == style
                    Card(
                        modifier = Modifier.clickable {
                            selectedStyle = style
                            onAvatarSelected("https://api.dicebear.com/10.x/$style/svg?seed=$selectedSeed")
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) WatermelonRed.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Text(
                            label,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        
        // User Inputs at bottom
        OutlinedTextField(
            value = editState.displayName,
            onValueChange = onDisplayNameChange,
            label = { Text("Display Name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = editState.username,
            onValueChange = onUsernameChange,
            label = { Text("Username") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = editState.avatarUrl,
            onValueChange = { onAvatarUrlSelected(it) },
            label = { Text("Custom Image URL") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        editState.error?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.height(24.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(
                onClick = onSave,
                modifier = Modifier.weight(1f),
                enabled = !editState.isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = WatermelonRed)
            ) {
                if (editState.isSaving) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("Save")
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
