package com.iptvdoom.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.iptvdoom.app.data.settings.BadgeKind
import com.iptvdoom.app.data.settings.BadgeSettings
import com.iptvdoom.app.data.settings.BadgeStyle
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.THEME_NEUTRAL
import com.iptvdoom.app.data.settings.THEME_PRIMARY
import com.iptvdoom.app.data.settings.THEME_SECONDARY
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BadgeSettingsEntryPoint {
    fun settingsRepository(): SettingsRepository
}

/** Configuración de los badges, en vivo (cambia al momento cuando se edita en Ajustes). */
@Composable
fun rememberBadgeSettings(): State<BadgeSettings> {
    val ctx = LocalContext.current.applicationContext
    val repo = remember(ctx) { EntryPointAccessors.fromApplication(ctx, BadgeSettingsEntryPoint::class.java).settingsRepository() }
    return repo.badges.collectAsState(initial = BadgeSettings())
}

@Composable
fun badgeColor(kind: BadgeKind, cfg: BadgeSettings): Color = when (val c = cfg.colorOf(kind)) {
    THEME_PRIMARY -> MaterialTheme.colorScheme.primary
    THEME_SECONDARY -> MaterialTheme.colorScheme.secondary
    THEME_NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
    else -> Color(c.toInt())
}

/** Un badge con el estilo, tamaño, forma y color escogidos en Ajustes. */
@Composable
fun StreamBadge(text: String, kind: BadgeKind, cfg: BadgeSettings) {
    val base = badgeColor(kind, cfg)
    val neutral = cfg.colorOf(kind) == THEME_NEUTRAL
    val shape = RoundedCornerShape(cfg.shape.radiusDp.dp)
    val style = MaterialTheme.typography.labelLarge
    // Ojo: el tema no define lineHeight (Unspecified) y multiplicar Unspecified hace fallar la app
    val fs = if (style.fontSize.isSpecified) style.fontSize * cfg.size.scale else (14 * cfg.size.scale).sp
    val scaled = if (style.lineHeight.isSpecified) style.copy(fontSize = fs, lineHeight = style.lineHeight * cfg.size.scale) else style.copy(fontSize = fs)
    val padH = (6 * cfg.size.scale).dp
    val padV = (1 * cfg.size.scale).dp
    when (cfg.style) {
        BadgeStyle.FILLED -> Text(
            text, style = scaled,
            color = if (neutral) MaterialTheme.colorScheme.onSurface else if (base.luminance() > 0.45f) Color.Black else Color.White,
            modifier = Modifier.background(base, shape).padding(horizontal = padH, vertical = padV),
        )
        BadgeStyle.OUTLINED -> Text(
            text, style = scaled,
            color = if (neutral) MaterialTheme.colorScheme.onSurface else base,
            modifier = Modifier.border(1.5.dp, if (neutral) MaterialTheme.colorScheme.outline else base, shape).padding(horizontal = padH, vertical = padV),
        )
        BadgeStyle.TEXT -> Text(
            text, style = scaled,
            color = if (neutral) MaterialTheme.colorScheme.onSurfaceVariant else base,
            modifier = Modifier.padding(vertical = padV),
        )
    }
}
