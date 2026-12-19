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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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

/** Flip to true when paid plans launch; until then non-premium users see "Coming soon". */
private const val PREMIUM_PURCHASES_ENABLED = false

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumScreen(
    viewModel: PremiumViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
    onStartCheckout: (orderId: String, amountPaise: Int, planLabel: String) -> Unit = { _, _, _ -> }
) {
    val isPremium by viewModel.isPremium.collectAsState()
    val planExpiresAt by viewModel.planExpiresAt.collectAsState()

    Scaffold(
        containerColor = PremiumBlack
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // New Watermelon Sky Background
            coil.compose.AsyncImage(
                model = "https://lh3.googleusercontent.com/aida-public/AB6AXuDV1fl35BqPJLlVDNktYqyjZUS3W0aVyrMLky79o_w01oLBjQ7zy_ipfyVAp1vUGxFACa0uSv4KRkbfc4U7Ww13woh8htI3pkaRJnNg3qsp9gDBbsMhgoujUb35PlLKVXHc_9YSkNzG-1C0FusrJNBFgrzS4FWvVcNX1mcO0mXPLcsQy_kepX193OwxxfWjs5Zm84zLwsTMI9C8WzEgMKY1y7Lfh800fr4rKDKopYQwQruu4Kg5CRxBqzh5cPZlZRRto58",
                contentDescription = "Background",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
            
            // Subtle overlay to ensure text contrast if they are not active
            if (!isPremium) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
                AnimatedRedGlowBackground()
            }

            Column(modifier = Modifier.fillMaxSize()) {
                // Header Branding
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 80.dp, bottom = 64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Watermelon",
                        color = PremiumRed,
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = PremiumRed.copy(alpha = 0.5f),
                                blurRadius = 30f
                            )
                        )
                    )
                }

                if (isPremium) {
                    PremiumActiveContent(planExpiresAt)
                } else if (PREMIUM_PURCHASES_ENABLED) {
                    SubscriptionPlansContent(viewModel, onStartCheckout)
                } else {
                    PremiumComingSoonContent()
                }
            }

            androidx.compose.material3.IconButton(
                onClick = onBack,
                modifier = Modifier.padding(8.dp).align(Alignment.TopStart)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun PremiumComingSoonContent() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(PremiumRed)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text("COMING SOON", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Watermelon Premium",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "We're getting Premium ready. Everything in Watermelon stays free until then.",
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.75f),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(28.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = PremiumDarkSurface.copy(alpha = 0.85f))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    "What's coming",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(12.dp))
                listOf("Ad-free listening", "More playlists", "Offline playback", "Exclusive themes").forEach { feature ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = PremiumRed, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(feature, color = Color.White, style = MaterialTheme.typography.bodyLarge)
                    }
                }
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
    val pendingOrderId by viewModel.pendingOrderId.collectAsState()
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Upgrade to Premium",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Enjoy ad-free, unlimited high fidelity music. Unlock all premium features immediately.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.9f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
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
        
        if (pendingOrderId != null) {
            Spacer(modifier = Modifier.height(24.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Did you complete the payment?",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { viewModel.verifyPayment(pendingOrderId!!) },
                        colors = ButtonDefaults.buttonColors(containerColor = PremiumRed),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isLoading
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Verify My Payment", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        
        Spacer(modifier = Modifier.height(48.dp))

        // Yearly Plan (Primary)
        YearlyPlanCard(isLoading) {
            viewModel.createOrder("yearly", 199) { orderId ->
                onStartCheckout(orderId, 199, "Yearly Plan")
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Monthly Plan
        MonthlyPlanCard(isLoading) {
            viewModel.createOrder("monthly", 29) { orderId ->
                onStartCheckout(orderId, 29, "Monthly Plan")
            }
        }
        
        Spacer(modifier = Modifier.height(64.dp))
    }
}

@Composable
private fun YearlyPlanCard(isLoading: Boolean, onSelect: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 2.dp,
                color = PremiumRed,
                shape = RoundedCornerShape(16.dp)
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0x1A1010).copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            // Badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(50))
                    .background(PremiumRed)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "BEST VALUE",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }

            Column {
                Text(
                    text = "Yearly Plan",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "₹199",
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White
                    )
                    Text(
                        text = " / year",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 4.dp, start = 6.dp)
                    )
                }
                
                Spacer(modifier = Modifier.height(16.dp))
                
                val features = listOf(
                    "Ad-free experience",
                    "Unlimited playlists",
                    "Offline playback"
                )
                
                features.forEach { feature ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Included",
                            tint = PremiumRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = feature,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                }
                
                Spacer(modifier = Modifier.height(24.dp))
                
                Button(
                    onClick = onSelect,
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PremiumRed,
                        disabledContainerColor = PremiumRed.copy(alpha = 0.5f)
                    )
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Get Yearly Plan",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = Color.Black
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyPlanCard(isLoading: Boolean, onSelect: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.1f),
                shape = RoundedCornerShape(16.dp)
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0x1A1010).copy(alpha = 0.85f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "Monthly Plan",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "₹29",
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White
                )
                Text(
                    text = " / month",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(bottom = 4.dp, start = 6.dp)
                )
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            val features = listOf(
                "Completely ad-free",
                "Unlimited skips"
            )
            
            features.forEach { feature ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle, // using filled as fallback for check
                        contentDescription = "Included",
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = feature,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Button(
                onClick = onSelect,
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .border(1.dp, PremiumRed.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent
                )
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = PremiumRed, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = "Start Monthly Plan",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = PremiumRed
                    )
                }
            }
        }
    }
}

@Composable
private fun PremiumActiveContent(planExpiresAt: String?) {
    val dateDisplay = try {
        if (planExpiresAt != null) {
            val parts = planExpiresAt.split("T")[0].split("-")
            if (parts.size == 3) {
                val year = parts[0]
                val monthStr = parts[1]
                val day = parts[2]
                val months = listOf("", "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
                val month = months.getOrNull(monthStr.toIntOrNull() ?: 0) ?: monthStr
                "$month $day, $year"
            } else planExpiresAt.split("T")[0]
        } else "Unknown Date"
    } catch (e: Exception) { planExpiresAt?.split("T")?.get(0) ?: "Unknown Date" }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Premium Icon container
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.4f))
                .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape)
                .blur(10.dp)
        )
        Box(
            modifier = Modifier
                .offset(y = (-112).dp)
                .size(112.dp)
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            coil.compose.AsyncImage(
                model = "https://lh3.googleusercontent.com/aida-public/AB6AXuCGQyGSkYknJoT1DqQLeP7NaeqEgjOpFmJthGto6WxuHOfoOZfSvl6g70hXiyI3wo5Kt0tJD4kYd3bzR1iYJBRollYUUVp_mpzlU-KmFzadSstoAYLfwAyS8O8_1Vml66yQs1WGL7JyNuVbAnpeY0w58B65bFtfp2o7R5WhT-zC5Bh3Jvcr3kWoVfhNcMAJjm5LT5HVAP-IqFgPqhvQuzrjCsn8CQ8U6ynyaOxct4cd5Nl-kAAzo77y2JOICkOFmsEcQJU",
                contentDescription = "Logo",
                modifier = Modifier.size(64.dp)
            )
        }
        
        Spacer(modifier = Modifier.height(32.dp))

        // Status Pill
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.6f))
                .border(1.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(50))
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val infinite = rememberInfiniteTransition()
            val alpha by infinite.animateFloat(
                initialValue = 0.4f,
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = tween(1000, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                )
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF34647).copy(alpha = alpha))
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "PREMIUM ACTIVE",
                color = Color(0xFF1A1A1C),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Access Unlocked",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
            color = Color(0xFF1A1A1C),
            letterSpacing = (-0.5).sp
        )
        
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Welcome to the elite circle. Your high-fidelity, ad-free listening experience is ready.",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = Color(0xFF333333),
            textAlign = TextAlign.Center,
            lineHeight = 24.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(32.dp))

        // Details Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF1A1A1C).copy(alpha = 0.1f)))
            Spacer(modifier = Modifier.height(32.dp))
            Text(
                text = "NEXT RENEWAL",
                color = Color(0xFF1A1A1C).copy(alpha = 0.6f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = dateDisplay,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color(0xFF1A1A1C),
                letterSpacing = 0.5.sp
            )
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
