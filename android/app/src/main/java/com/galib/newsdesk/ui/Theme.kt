package com.galib.newsdesk.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

/** The same meanings as the Windows app: red important, blue central bank; impact colours. */
object Palette {
    val Important = Color(0xFFFF6B6B)
    val Bank = Color(0xFF82B1FF)
    val Accent = Color(0xFF6EA8FF)
    val High = Color(0xFFFF6B6B)
    val Medium = Color(0xFFFFA94D)
    val Low = Color(0xFFD9C45A)
    val Muted = Color(0xFF9A9A9A)
    val Ok = Color(0xFF6FCF97)
}

/** Dark only: pure black for the OLED screen, or a dark grey. */
@Composable
fun NewsTheme(black: Boolean, content: @Composable () -> Unit) {
    val bg = if (black) Color.Black else Color(0xFF151515)
    val scheme = darkColorScheme(
        primary = Palette.Accent,
        onPrimary = Color.Black,
        primaryContainer = Color(0xFF1A3A66),
        onPrimaryContainer = Color(0xFFD6E4FF),
        secondaryContainer = Color(0xFF22324A),
        onSecondaryContainer = Color(0xFFD6E4FF),
        background = bg,
        onBackground = Color(0xFFE8E8E8),
        surface = bg,
        onSurface = Color(0xFFE8E8E8),
        surfaceVariant = Color(0xFF1E1E1E),
        onSurfaceVariant = Color(0xFFB4B4B4),
        surfaceContainerLowest = bg,
        surfaceContainerLow = if (black) Color(0xFF080808) else Color(0xFF1A1A1A),
        surfaceContainer = if (black) Color(0xFF0E0E0E) else Color(0xFF1E1E1E),
        surfaceContainerHigh = if (black) Color(0xFF161616) else Color(0xFF242424),
        surfaceContainerHighest = if (black) Color(0xFF1E1E1E) else Color(0xFF2B2B2B),
        outline = Color(0xFF4A4A4A),
        outlineVariant = Color(0xFF262626),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

/** The time now, updated every periodMs (for "in 12m" / "3m ago"). */
@Composable
fun rememberNow(periodMs: Long): State<Long> = produceState(System.currentTimeMillis(), periodMs) {
    while (true) {
        delay(periodMs)
        value = System.currentTimeMillis()
    }
}
