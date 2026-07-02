package com.watermelon.app.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.hilt.navigation.compose.hiltViewModel
import com.watermelon.core.designsystem.theme.WatermelonRed

val PremiumRed = WatermelonRed
val PremiumRedDark = Color(0xFFFF6F61)
val PremiumDarkSurface = Color(0xFF1E1E1E)
val PremiumBlack = Color(0xFF0F0F0F)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumScreen(
    viewModel: PremiumViewModel = hiltViewModel(),
    onStartCheckout: (orderId: String, amountPaise: Int, planLabel: String) -> Unit = { _, _, _ -> }
) {
    val isPremium by viewModel.isPremium.collectAsState()
    val planExpiresAt by viewModel.planExpiresAt.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Watermelon Premium",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = PremiumRed
                )
            )
        },
        containerColor = PremiumBlack
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AnimatedRedGlowBackground()

            if (isPremium) {
                PremiumActiveContent(planExpiresAt)
            } else {
                SubscriptionPlansContent(viewModel, onStartCheckout)
            }
        }
    }
}

@Composable
private fun SubscriptionPlansContent(
    viewModel: PremiumViewModel,
    onStartCheckout: (orderId: String, amountPaise: Int, planLabel: String) -> Unit
) {
    val error by viewModel.error.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .size(100.dp)
                .background(Brush.radialGradient(
                    colors = listOf(PremiumRed.copy(alpha = 0.2f), Color.Transparent)
                ), shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            PulsingPremiumIcon()
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Upgrade to Premium",
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Enjoy ad-free, unlimited high fidelity music.\nUnlock all features immediately.",
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.7f),
            textAlign = TextAlign.Center
        )
        
        if (error != null) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Error",
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = error!!,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.height(32.dp))

        // Yearly Plan Card (Highlighted)
        PlanCard(
            title = "Yearly Plan",
            price = "₹199",
            duration = "/ year",
            features = listOf(
                "All premium features",
                "Cheapest long-term plan",
                "Full ad-free experience",
                "Save 42% annually"
            ),
            isPopular = true,
            isLoading = isLoading,
            onSelect = {
                viewModel.createOrder("yearly", 199) { orderId ->
                    onStartCheckout(orderId, 199, "Yearly Plan")
                }
            }
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Monthly Plan Card
        PlanCard(
            title = "Monthly Plan",
            price = "₹29",
            duration = "/ month",
            features = listOf(
                "Completely ad-free",
                "Unlimited playlists & blends",
                "Smooth uninterrupted playback",
                "Better profile effects"
            ),
            isPopular = false,
            isLoading = isLoading,
            onSelect = {
                viewModel.createOrder("monthly", 29) { orderId ->
                    onStartCheckout(orderId, 29, "Monthly Plan")
                }
            }
        )
        Spacer(modifier = Modifier.height(40.dp))
    }
}

@Composable
private fun PlanCard(
    title: String,
    price: String,
    duration: String,
    features: List<String>,
    isPopular: Boolean,
    isLoading: Boolean,
    onSelect: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isPopular) 2.dp else 1.dp,
                brush = Brush.verticalGradient(
                    colors = if (isPopular) listOf(PremiumRed, PremiumRedDark) else listOf(Color.White.copy(alpha = 0.2f), Color.Transparent)
                ),
                shape = RoundedCornerShape(24.dp)
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = PremiumDarkSurface.copy(alpha = 0.7f)),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isPopular) 16.dp else 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(32.dp)
        ) {
            if (isPopular) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Brush.horizontalGradient(listOf(PremiumRed, PremiumRedDark)))
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "BEST VALUE",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
            
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = price,
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = PremiumRed
                )
                Text(
                    text = duration,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.padding(bottom = 8.dp, start = 8.dp)
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            
            features.forEach { feature ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Included",
                        tint = PremiumRed,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = feature,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
            
            Button(
                onClick = onSelect,
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isPopular) PremiumRed else Color.White.copy(alpha = 0.1f),
                    disabledContainerColor = if (isPopular) PremiumRed.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.05f)
                )
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = "Get $title",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun PremiumActiveContent(planExpiresAt: String?) {
    // Format the date if available
    val dateDisplay = try {
        if (planExpiresAt != null) {
            // Very simple fallback formatting for ISO string if full date formatting is complex
            val parts = planExpiresAt.split("T")[0].split("-")
            if (parts.size == 3) {
                val year = parts[0]
                val monthStr = parts[1]
                val day = parts[2]
                val months = listOf("", "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
                val month = months.getOrNull(monthStr.toIntOrNull() ?: 0) ?: monthStr
                "$month $day, $year"
            } else {
                planExpiresAt.split("T")[0]
            }
        } else {
            "Unknown Date"
        }
    } catch (e: Exception) {
        planExpiresAt?.split("T")?.get(0) ?: "Unknown Date"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        PulsingPremiumIcon()
        Spacer(modifier = Modifier.height(40.dp))
        Text(
            text = "You are Premium!",
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
            color = PremiumRed
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Thank you for subscribing to Watermelon Premium. Enjoy an ad-free, high definition listening experience.",
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            lineHeight = 26.sp
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Your subscription is valid until:\n$dateDisplay",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
            lineHeight = 24.sp
        )
        Spacer(modifier = Modifier.height(48.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(40.dp))
                .background(Brush.horizontalGradient(listOf(PremiumRed, PremiumRedDark)))
                .padding(horizontal = 32.dp, vertical = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.WorkspacePremium, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                Text("Membership Active", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun AnimatedRedGlowBackground() {
    val infinite = rememberInfiniteTransition(label = "glow")
    val offset1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(8000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow1"
    )
    val offset2 by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(10000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow2"
    )
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .size(350.dp)
                .align(Alignment.TopStart)
                .padding(top = (offset1 * 60 + 20).dp, start = (offset1 * 30).dp)
                .blur(120.dp)
                .background(PremiumRedDark.copy(alpha = 0.15f), CircleShape)
        )
        Box(
            modifier = Modifier
                .size(300.dp)
                .align(Alignment.BottomEnd)
                .padding(bottom = (offset2 * 60 + 40).dp, end = (offset2 * 30).dp)
                .blur(100.dp)
                .background(PremiumRed.copy(alpha = 0.1f), CircleShape)
        )
    }
}

@Composable
private fun PulsingPremiumIcon() {
    val infinite = rememberInfiniteTransition(label = "pulse")
    val scale by infinite.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "icon_pulse"
    )
    Box(
        modifier = Modifier
            .size(140.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(PremiumRed.copy(alpha = 0.25f), Color.Transparent)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(90.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(PremiumRed, PremiumRedDark)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text("🍉", fontSize = 42.sp)
        }
    }
}
