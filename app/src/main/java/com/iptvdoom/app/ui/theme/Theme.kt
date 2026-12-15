package com.iptvdoom.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.iptvdoom.app.data.settings.AppTheme

/** Colores de acento de cada tema (todos oscuros). */
private data class Palette(val primary: Color, val secondary: Color, val background: Color, val surface: Color)

private fun paletteFor(theme: AppTheme) = when (theme) {
    // Dorado de cine, a juego con el logo y la intro
    AppTheme.CINE -> Palette(Color(0xFFE8C26A), Color(0xFFFFB547), Color(0xFF0B0906), Color(0xFF18140D))
    AppTheme.DOOM -> Palette(Color(0xFFE53935), Color(0xFFFF6D00), Color(0xFF0B0B0E), Color(0xFF17151A))
    AppTheme.TOXIC -> Palette(Color(0xFF76FF03), Color(0xFF00E5FF), Color(0xFF0A0D0A), Color(0xFF141A14))
    AppTheme.OCEAN -> Palette(Color(0xFF2979FF), Color(0xFF00E5FF), Color(0xFF080B12), Color(0xFF121826))
    AppTheme.AMOLED -> Palette(Color(0xFFFF1744), Color(0xFFFFC400), Color(0xFF000000), Color(0xFF0E0E0E))
}

/** Indica si las animaciones están activas (ajuste del usuario). */
val LocalAnimations = staticCompositionLocalOf { true }

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Black, fontSize = 26.sp, letterSpacing = 0.5.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
)

@Composable
fun IptvDoomTheme(theme: AppTheme = AppTheme.CINE, animations: Boolean = true, content: @Composable () -> Unit) {
    val p = paletteFor(theme)
    // Transición suave al cambiar de tema
    val spec = tween<Color>(if (animations) 450 else 0)
    val primary by animateColorAsState(p.primary, spec, label = "primary")
    val secondary by animateColorAsState(p.secondary, spec, label = "secondary")
    val background by animateColorAsState(p.background, spec, label = "bg")
    val surface by animateColorAsState(p.surface, spec, label = "surface")

    val scheme = darkColorScheme(
        primary = primary,
        onPrimary = Color.Black,
        secondary = secondary,
        onSecondary = Color.Black,
        tertiary = secondary,
        background = background,
        onBackground = Color(0xFFECECEC),
        surface = surface,
        onSurface = Color(0xFFECECEC),
        surfaceVariant = surface.copy(alpha = 1f).let { Color(it.red * 0.8f + 0.05f, it.green * 0.8f + 0.05f, it.blue * 0.8f + 0.06f) },
        onSurfaceVariant = Color(0xFFB8B8C0),
        surfaceContainer = surface,
        // Tonos derivados de la superficie del tema (antes fijos en violeta)
        surfaceContainerHigh = Color((surface.red * 1.35f + 0.02f).coerceAtMost(1f), (surface.green * 1.35f + 0.02f).coerceAtMost(1f), (surface.blue * 1.35f + 0.02f).coerceAtMost(1f)),
        outline = Color((surface.red * 2.2f + 0.04f).coerceAtMost(1f), (surface.green * 2.2f + 0.04f).coerceAtMost(1f), (surface.blue * 2.2f + 0.04f).coerceAtMost(1f)),
        error = Color(0xFFFF5252),
    )
    CompositionLocalProvider(LocalAnimations provides animations) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}
