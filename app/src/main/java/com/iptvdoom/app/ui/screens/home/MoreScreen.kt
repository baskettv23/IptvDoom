package com.iptvdoom.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.ui.navigation.Dest

/**
 * Menú "Más" del teléfono con los destinos que no caben en la barra inferior.
 * En cuadrícula y desplazable, para que en pantallas pequeñas se vean todos
 * (antes Ajustes, Servicios y Actualizar quedaban cortados abajo).
 */
@Composable
fun MoreScreen(onOpen: (Dest) -> Unit, onUpdate: () -> Unit) {
    val bottom = setOf(Dest.LIVE, Dest.MOVIES, Dest.SERIES, Dest.GUIDE, Dest.MORE)
    val dests = Dest.entries.filter { it !in bottom }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Más", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        items(dests, key = { it.route }) { d -> Tile(d.label, d.icon, Color(d.color)) { onOpen(d) } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Tile("Buscar actualización", Icons.Default.SystemUpdate, MaterialTheme.colorScheme.primary, highlight = true, onClick = onUpdate)
        }
    }
}

@Composable
private fun Tile(label: String, icon: ImageVector, color: Color, highlight: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).tvFocus(shape, 1.03f).clip(shape)
            .background(if (highlight) color.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color)
        Text(
            label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
