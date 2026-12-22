package com.watermelon.app.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.watermelon.app.BuildConfig
import com.watermelon.core.designsystem.theme.WatermelonRed

private fun openUrl(context: android.content.Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    } catch (_: Exception) { /* ignore */ }
}

private fun sendEmail(context: android.content.Context, email: String) {
    try {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$email")
        }
        context.startActivity(intent)
    } catch (_: Exception) { /* ignore */ }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        AboutScreenContent(paddingValues = padding)
    }
}

private const val DEVELOPER_NAME = "Satyam Pote"
private const val DEVELOPER_GITHUB = "https://github.com/SatyamPote"
private const val DEVELOPER_EMAIL = "satyampote9999@gmail.com"
private const val REPO_URL = "https://github.com/watermelon-music/Watermelon-apk"

@Composable
fun AboutScreenContent(paddingValues: PaddingValues) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val website = com.watermelon.data.BuildConfig.WEBSITE_URL.trimEnd('/')
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues)
            .verticalScroll(scrollState)
    ) {
        // ── Hero ─────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(WatermelonRed.copy(alpha = 0.28f), colors.surface)
                    )
                )
                .padding(vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(colors.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(com.watermelon.app.R.drawable.about_logo),
                        contentDescription = "Watermelon logo",
                        modifier = Modifier.size(72.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Watermelon",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Free music, made to share",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(WatermelonRed.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = WatermelonRed
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // ── Developer ────────────────────────────────────────────
        SectionLabel("Made by")
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(0.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface)
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SubcomposeAsyncImage(
                        model = "$DEVELOPER_GITHUB.png?size=160",
                        contentDescription = DEVELOPER_NAME,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .border(2.dp, WatermelonRed, CircleShape),
                        error = { DeveloperInitial() },
                        loading = { DeveloperInitial() }
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = DEVELOPER_NAME,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface
                        )
                        Text(
                            text = "Creator & developer",
                            style = MaterialTheme.typography.bodyMedium,
                            color = WatermelonRed
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Watermelon is designed and built by one person: the Android app, the server, the website and everything in between.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(Icons.Default.Code, "GitHub", Modifier.weight(1f)) { openUrl(context, DEVELOPER_GITHUB) }
                    PillButton(Icons.Default.Email, "Email", Modifier.weight(1f)) { sendEmail(context, DEVELOPER_EMAIL) }
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // ── Links ────────────────────────────────────────────────
        SectionLabel("Watermelon")
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(0.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface)
        ) {
            AboutLinkItem(Icons.Default.Language, "Website", website.removePrefix("https://")) { openUrl(context, website) }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            AboutLinkItem(Icons.Default.NewReleases, "What's new", "Every release and what changed") { openUrl(context, "$website/docs/changelog") }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            AboutLinkItem(Icons.Default.BugReport, "Report a problem", "Tell me what went wrong") { openUrl(context, "$REPO_URL/issues") }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            AboutLinkItem(Icons.Default.Code, "Source code", "Open source under the MIT license") { openUrl(context, REPO_URL) }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            AboutLinkItem(Icons.Default.Share, "Share Watermelon", "Send the app to a friend") {
                val text = "Check out Watermelon - free music for Android 🍉\n$website/#install"
                runCatching {
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) },
                            "Share Watermelon"
                        )
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // ── App info ─────────────────────────────────────────────
        SectionLabel("App info")
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(0.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface)
        ) {
            InfoRow(label = "Version", value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            InfoRow(label = "Package", value = context.packageName)
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            InfoRow(label = "Android", value = "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            InfoRow(label = "Built with", value = "Kotlin · Jetpack Compose")
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = colors.surfaceVariant)
            InfoRow(label = "Audio engine", value = "Media3 / ExoPlayer")
        }

        Spacer(Modifier.height(24.dp))

        Text(
            text = "Made with ❤️ in India by $DEVELOPER_NAME\n© 2026 Watermelon",
            style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center),
            color = colors.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        )

        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, bottom = 8.dp)
    )
}

@Composable
private fun DeveloperInitial() {
    Box(
        modifier = Modifier.fillMaxSize().background(WatermelonRed),
        contentAlignment = Alignment.Center
    ) {
        Text("S", color = Color.White, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun PillButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = WatermelonRed, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun AboutLinkItem(
    icon: ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(WatermelonRed.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = WatermelonRed,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
