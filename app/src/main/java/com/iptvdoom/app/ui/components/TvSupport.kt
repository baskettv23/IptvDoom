package com.iptvdoom.app.ui.components

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.pm.PackageManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** True en Google TV / Android TV (modo televisión o leanback). */
fun Context.isTv(): Boolean {
    val ui = getSystemService(UiModeManager::class.java)
    return ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

@Composable
fun rememberIsTv(): Boolean {
    val context = LocalContext.current
    return remember { context.isTv() }
}

/**
 * Desplazamiento estable para el D-pad: solo mueve la lista cuando el elemento
 * enfocado se acerca al borde, y lo deja con margen (así el zoom del foco no
 * se corta). Evita los "brincos" de la lista en la TV.
 */
@OptIn(ExperimentalFoundationApi::class)
val TvBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = containerSize * 0.14f
        val leading = offset
        val trailing = offset + size
        return when {
            leading >= margin && trailing <= containerSize - margin -> 0f
            size > containerSize - 2 * margin -> leading - margin
            leading < margin -> leading - margin
            else -> trailing - (containerSize - margin)
        }
    }
}
