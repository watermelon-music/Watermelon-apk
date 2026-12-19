package com.watermelon.core.designsystem.layout

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Height taken by the floating mini-player above the bottom nav (0.dp when it is hidden).
 * Screen content scrolls behind the mini-player; use this to lift FABs or pad the end of a list.
 */
val LocalMiniPlayerInset = staticCompositionLocalOf { 0.dp }

/** Mini-player card height (58dp) + the gap above the bottom nav. */
val MiniPlayerFloatingHeight: Dp = 58.dp + 6.dp
