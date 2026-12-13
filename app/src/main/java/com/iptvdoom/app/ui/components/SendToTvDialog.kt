package com.iptvdoom.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iptvdoom.app.data.transfer.BackupManager
import com.iptvdoom.app.data.transfer.FoundTv
import com.iptvdoom.app.data.transfer.TransferSender
import com.iptvdoom.app.util.toUserMessage
import kotlinx.coroutines.launch

/**
 * Lado móvil: "Enviar todo a la TV". Busca televisores con el receptor
 * abierto en la misma Wi-Fi y, con un toque, les pasa toda la configuración.
 */
@Composable
fun SendToTvDialog(sender: TransferSender, onDismiss: () -> Unit) {
    DisposableEffect(Unit) {
        sender.startDiscovery()
        onDispose { sender.stopDiscovery() }
    }
    val found by sender.found.collectAsState()
    val summary by produceState<BackupManager.Summary?>(null) { value = runCatching { sender.summary() }.getOrNull() }
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var manual by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    fun sendAction(label: String, block: suspend () -> Unit) {
        sending = label
        result = null
        scope.launch {
            result = runCatching { block() }.fold(
                { true to "Enviado a $label ✓. Mira la TV: está cargando todo (las listas grandes tardan un poco)." },
                { false to it.toUserMessage() },
            )
            sending = null
        }
    }

    AlertDialog(
        onDismissRequest = { if (sending == null) onDismiss() },
        title = { Text("Enviar todo a la TV") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                summary?.let {
                    Text(
                        "Se enviarán ${it.playlists} listas, ${it.addons} addons, ${it.nuvioRepos} repositorios de Nuvio, " +
                            "${it.keys} claves de servicios y tus ajustes.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("1. En la TV abre Ajustes › «Recibir del móvil».\n2. Toca la TV cuando aparezca aquí.")
                if (found.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp))
                    Text("  Buscando televisores en tu Wi-Fi…")
                }
                found.forEach { tv: FoundTv ->
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = sending == null) { sendAction(tv.name) { sender.send(tv) } }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Tv, null, tint = MaterialTheme.colorScheme.primary)
                            Text("  ${tv.name}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (sending == tv.name) CircularProgressIndicator(Modifier.size(22.dp)) else Text("Enviar ›", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                result?.let { (ok, msg) -> Text(msg, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }

                TextButton(onClick = { manual = !manual }) { Text(if (manual) "Ocultar envío manual" else "¿No aparece la TV? Escribir la dirección") }
                if (manual) {
                    OutlinedTextField(address, { address = it.trim() }, label = { Text("Dirección que muestra la TV (192.168.x.x:8765)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(code, { code = it.trim() }, label = { Text("Código") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { sendAction(address) { sender.sendManual(address, code) } }, enabled = sending == null && address.isNotBlank()) {
                        Text("Enviar")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = sending == null) { Text("Cerrar") } },
    )
}
