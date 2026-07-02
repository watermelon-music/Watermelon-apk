package com.watermelon.app.screens

import androidx.compose.ui.graphics.Color

fun getLevelColor(level: Int): Color {
    return when {
        level in 1..10 -> Color(0xFF7A0000)
        level in 11..20 -> Color(0xFFA00014)
        level in 21..30 -> Color(0xFFB0005A)
        level in 31..40 -> Color(0xFF6A00B8)
        level in 41..50 -> Color(0xFF4A00FF)
        level in 51..60 -> Color(0xFF005DFF)
        level in 61..70 -> Color(0xFF00A8C6)
        level in 71..80 -> Color(0xFF00C853)
        level in 81..90 -> Color(0xFF64DD17)
        level in 91..95 -> Color(0xFFFF6D00)
        level in 96..99 -> Color(0xFFFFC400)
        else -> Color(0xFFFFD700)
    }
}