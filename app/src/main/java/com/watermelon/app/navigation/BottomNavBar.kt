package com.watermelon.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.watermelon.core.designsystem.theme.WatermelonRed

sealed class BottomNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    data object Home : BottomNavItem("home", "Home", Icons.Filled.Home)
    data object Radio : BottomNavItem("radio", "Radio", Icons.Filled.Radio)
    data object Search : BottomNavItem("search", "Search", Icons.Filled.Search)
    data object Library : BottomNavItem("library", "Playlist", Icons.Filled.LibraryMusic)
}

val bottomNavItems = listOf(
    BottomNavItem.Home,
    BottomNavItem.Radio,
    BottomNavItem.Search,
    BottomNavItem.Library
)

@Composable
fun BottomNavBar(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    // Custom compact bar: Material's NavigationBar reserves extra space above the icons.
    // The background also covers the system gesture area below.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
            .height(60.dp)
            // Lift the icons/labels away from the gesture handle.
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        bottomNavItems.forEach { item ->
            val selected = currentRoute == item.route
            val tint = if (selected) WatermelonRed else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onNavigate(item.route) }
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                        .padding(horizontal = 18.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(item.icon, contentDescription = item.label, tint = tint, modifier = Modifier.size(24.dp))
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(item.label, style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
    }
}

/**
 * Switch to a bottom-nav tab. Other tabs keep their saved state (scroll position etc.);
 * Home always lands on the Home screen itself — restoring its saved stack used to reopen
 * whatever was pushed on top of it (Search, Now Playing…), so tapping Home seemed to do nothing.
 */
fun androidx.navigation.NavController.navigateToTab(route: String) {
    if (route == BottomNavItem.Home.route) {
        if (!popBackStack(route, inclusive = false)) {
            navigate(route) { launchSingleTop = true }
        }
        return
    }
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
