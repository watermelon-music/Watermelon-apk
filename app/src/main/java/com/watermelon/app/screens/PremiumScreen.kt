package com.watermelon.app.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.watermelon.core.designsystem.theme.WatermelonRed
import com.watermelon.data.remote.payments.BackendPlan
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The user's plan, or the plans to buy. Paying happens on Cashfree's page in the browser. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumScreen(
    viewModel: PremiumViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
    onStartCheckout: (orderId: String, amountPaise: Int, planLabel: String) -> Unit = { _, _, _ -> }
) {
    val ready by viewModel.isReady.collectAsStateWithLifecycle()
    val isPremium by viewModel.isPremium.collectAsStateWithLifecycle()
    val expiresAt by viewModel.planExpiresAt.collectAsStateWithLifecycle()
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val busy by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val pending by viewModel.pendingOrderId.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.loadPlans() }
    // Back from the payment page: see by itself whether it was paid.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.pendingOrderId.value?.let { viewModel.verifyPayment(it, quiet = true) } }

    val list = plans?.getOrNull().orEmpty()
    var chosenId by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = list.firstOrNull { it.id == chosenId } ?: list.firstOrNull()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, navigationIconContentColor = MaterialTheme.colorScheme.onBackground)
            )
        },
        bottomBar = {
            if (ready && !isPremium && pending == null && chosen != null) PayBar(chosen, busy) {
                viewModel.createOrder(chosen.id) { link -> onStartCheckout(link, chosen.amount, chosen.title) }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            if (!ready) {
                Waiting()
                return@Column
            }
            if (isPremium) {
                ActivePlan(expiresAt)
                return@Column
            }
            Heading("Music without ads", "Premium removes every ad in the phone app. It works with this account on any phone.")
            error?.let { Notice(it) }
            pending?.let { order ->
                PendingPayment(busy, onCheck = { viewModel.verifyPayment(order) }, onForget = viewModel::forgetOrder)
                return@Column
            }
            when {
                plans == null -> Waiting()
                chosen == null -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    Text("Prices can't be loaded right now.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = viewModel::loadPlans, border = BorderStroke(1.dp, WatermelonRed)) { Text("Try again", color = WatermelonRed) }
                }
                else -> {
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        list.forEach { plan -> PlanRow(plan, list, plan.id == chosen.id) { chosenId = plan.id } }
                    }
                    Included(listOf("No banner ads", "No video ads between songs", "You help keep Watermelon running"))
                }
            }
        }
    }
}

private val BackendPlan.title get() = if (days >= 365) "Yearly" else "Monthly"

/** "Save 42%" against buying the shortest plan again and again; null when it isn't cheaper. */
private fun BackendPlan.saving(all: List<BackendPlan>): Int? {
    val short = all.minByOrNull { it.days }?.takeIf { it.days < days } ?: return null
    val full = short.amount * Math.round(days / 30.4f)
    return (100 - amount * 100f / full).toInt().takeIf { it > 0 }
}

@Composable
private fun Heading(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(com.watermelon.core.designsystem.R.drawable.app_logo), null, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(10.dp))
            Text("Watermelon Premium", style = MaterialTheme.typography.titleMedium, color = WatermelonRed)
        }
        Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlanRow(plan: BackendPlan, all: List<BackendPlan>, selected: Boolean, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) WatermelonRed.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) WatermelonRed else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected, null, colors = RadioButtonDefaults.colors(selectedColor = WatermelonRed, unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(plan.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                plan.saving(all)?.let { "${plan.days} days, save $it%" } ?: "${plan.days} days",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text("\u20B9${plan.amount}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Included(points: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        points.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Check, null, tint = WatermelonRed, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
            }
        }
    }
}

@Composable
private fun PayBar(plan: BackendPlan, busy: Boolean, onPay: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            MainButton("Pay \u20B9${plan.amount}", busy, onPay)
            Text(
                "One payment by UPI, card or net banking. It never renews by itself.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun MainButton(text: String, busy: Boolean, onClick: () -> Unit) {
    Button(
        onClick, Modifier.fillMaxWidth().height(54.dp), enabled = !busy, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = WatermelonRed, contentColor = Color.White, disabledContainerColor = WatermelonRed.copy(alpha = 0.5f), disabledContentColor = Color.White
        )
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
        else Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PendingPayment(busy: Boolean, onCheck: () -> Unit, onForget: () -> Unit) {
    Panel {
        Text("Did you finish the payment?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Premium turns on as soon as Cashfree confirms it. That can take a minute.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        MainButton("Check my payment", busy, onCheck)
        TextButton(onForget, Modifier.fillMaxWidth(), enabled = !busy) { Text("I didn't pay", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun ActivePlan(expiresAt: String?) {
    val end = runCatching { LocalDate.parse(expiresAt!!.take(10)) }.getOrNull()
    Heading("Your music has no ads", "Thank you for supporting Watermelon.")
    Panel {
        if (end == null) {
            Text("Premium is on", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text("Your plan has no end date.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val left = ChronoUnit.DAYS.between(LocalDate.now(), end).coerceAtLeast(0)
            Text(
                if (left == 0L) "Ends today" else if (left == 1L) "1 day left" else "$left days left",
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = WatermelonRed
            )
            Text(
                "Active until ${end.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))}. It ends by itself and never renews; you can buy it again here afterwards.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Included(listOf("No banner ads", "No video ads between songs"))
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), RoundedCornerShape(20.dp)).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp), content = content
)

@Composable
private fun Notice(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(WatermelonRed.copy(alpha = 0.14f)).padding(16.dp)
)

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), Alignment.Center) { CircularProgressIndicator(color = WatermelonRed) }
