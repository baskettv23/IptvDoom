package com.iptvdoom.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iptvdoom.app.data.torrent.TorrentProgress
import kotlinx.coroutines.delay

/**
 * Diálogo "Preparando…" de los enlaces. Con un torrent dentro de la app
 * muestra los pasos, una barra de progreso del búfer y pares, velocidad y tiempo.
 */
@Composable
fun PreparingDialog(message: String, torrent: TorrentProgress?, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (torrent != null) "Preparando torrent" else "Preparando stream") },
        text = {
            if (torrent == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text(message)
                }
            } else TorrentPanel(torrent)
        },
        confirmButton = { TextButton(onClick = onCancel, modifier = Modifier.tvFocus()) { Text("Cancelar") } },
    )
}

@Composable
private fun TorrentPanel(p: TorrentProgress) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val secs = ((now - p.startedAt) / 1000).coerceAtLeast(0)
    val shown by animateFloatAsState(p.buffer, tween(600), label = "buffer")

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        // Pasos
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Step("1", "Buscar pares", done = !p.searching, active = p.searching)
            Step("2", "Cargar búfer", done = p.buffer >= 1f, active = !p.searching && p.buffer < 1f)
            Step("3", "Reproducir", done = false, active = p.buffer >= 1f)
        }
        // Barra
        val barMod = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50))
        if (p.searching) LinearProgressIndicator(modifier = barMod)
        else LinearProgressIndicator(progress = { shown }, modifier = barMod)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (p.searching) "Conectando con la red del torrent…" else "Búfer ${(shown * 100).toInt()}%",
                fontWeight = FontWeight.SemiBold,
            )
            Text("%d:%02d".format(secs / 60, secs % 60), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Datos
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("👥 ${p.peers} pares")
            Chip("🌱 ${p.seeds} semillas")
            Chip("⬇ " + if (p.speedKb >= 1024) "%.1f MB/s".format(p.speedKb / 1024f) else "${p.speedKb} KB/s")
        }
        if (!p.searching && p.peers == 0 && secs > 20) {
            Text("Pocos pares: si no avanza, cancela y prueba un enlace con más 👤.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Step(n: String, label: String, done: Boolean, active: Boolean) {
    val c = when {
        done -> MaterialTheme.colorScheme.primary
        active -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (done) "✓" else n, color = MaterialTheme.colorScheme.background, fontWeight = FontWeight.Bold,
            modifier = Modifier.size(22.dp).clip(RoundedCornerShape(50)).background(c).padding(top = 1.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Text(" $label", color = if (active || done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Chip(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
