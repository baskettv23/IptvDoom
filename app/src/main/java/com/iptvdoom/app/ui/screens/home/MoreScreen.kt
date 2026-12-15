package com.iptvdoom.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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

/** Menú "Más" del teléfono con los destinos que no caben en la barra inferior. */
@Composable
fun MoreScreen(onOpen: (Dest) -> Unit, onUpdate: () -> Unit) {
    val dests = listOf(Dest.SAGAS, Dest.COLLECTIONS, Dest.FAVORITES, Dest.SEARCH, Dest.DISCOVER, Dest.ADDONS, Dest.PLUGINS, Dest.CLOUD, Dest.PLAYLISTS, Dest.SERVICES, Dest.SETTINGS)
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Más", style = MaterialTheme.typography.headlineMedium)
        dests.forEach { d ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable { onOpen(d) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(d.icon, null, tint = MaterialTheme.colorScheme.primary)
                Text(d.label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
        // Botón de actualización de la APK
        val shape = RoundedCornerShape(14.dp)
        Row(
            Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                .clickable(onClick = onUpdate).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
            Text("Buscar actualización", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
        }
    }
}
