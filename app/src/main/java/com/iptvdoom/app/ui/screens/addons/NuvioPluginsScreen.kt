package com.iptvdoom.app.ui.screens.addons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.db.entity.NuvioPluginEntity
import com.iptvdoom.app.data.integrations.nuvio.NuvioRepository
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.ChannelLogo
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NuvioPluginsViewModel @Inject constructor(private val repo: NuvioRepository) : ViewModel() {
    val repos = repo.repos.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val plugins = repo.plugins.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private fun job(onResult: (String) -> Unit, block: suspend () -> String) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            onResult(runCatching { block() }.getOrElse { it.toUserMessage() })
            _busy.value = false
        }
    }

    fun addRepo(url: String, onResult: (String) -> Unit) = job(onResult) { repo.addRepo(url) }
    fun refresh(onResult: (String) -> Unit) = job(onResult) { repo.refreshAll().joinToString("\n").ifBlank { "Sin repositorios" } }
    fun removeRepo(url: String) { viewModelScope.launch { repo.removeRepo(url) } }
    fun toggle(p: NuvioPluginEntity) { viewModelScope.launch { repo.setEnabled(p, !p.enabled) } }
}

/**
 * Área de plugins de Nuvio: repositorios por URL (su manifest.json) y
 * activación de cada plugin. Sus enlaces aparecen junto a los de los addons.
 */
@Composable
fun NuvioPluginsScreen(main: MainViewModel) {
    val vm: NuvioPluginsViewModel = hiltViewModel()
    val repos by vm.repos.collectAsState()
    val plugins by vm.plugins.collectAsState()
    val busy by vm.busy.collectAsState()
    var url by remember { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Plugins de Nuvio", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.refresh(main::message) }, enabled = !busy, modifier = Modifier.tvFocus()) {
                    Icon(Icons.Default.Refresh, "Actualizar plugins")
                }
            }
            Text(
                "Pega la URL del repositorio (su manifest.json), la misma que usarías en Nuvio. Los plugins se ejecutan " +
                    "aislados dentro de la app y sus enlaces salen en la ficha junto a los de Torrentio y Comet, con latino primero. " +
                    "Necesitan la clave de TMDb (Servicios). Usa solo fuentes a las que tengas derecho.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url, onValueChange = { url = it.trim() }, singleLine = true,
                    label = { Text("URL del repositorio (manifest.json)") }, modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { vm.addRepo(url) { msg -> main.message(msg); if (msg.contains(" plugins")) url = "" } },
                    enabled = url.isNotBlank() && !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp)),
                ) { Text("Añadir") }
                if (busy) CircularProgressIndicator()
            }
            Text(
                "Desde el móvil también puedes enviarla con Ajustes › Pasar listas con QR (campo «Repositorios de Nuvio»).",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (repos.isEmpty()) item {
            Text("Sin repositorios todavía.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        repos.forEach { r ->
            item(key = "repo:" + r.url) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleLarge)
                        Text(r.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.removeRepo(r.url) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Quitar repositorio") }
                }
            }
            items(plugins.filter { it.repoUrl == r.url }, key = { it.key }) { p ->
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(p.logo, p.name, 40.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text("${p.name}  ${p.version}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull(
                                    p.types.replace("movie", "películas").replace("tv", "series").replace(",", " · "),
                                    p.description,
                                ).joinToString(" — "),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = p.enabled, onCheckedChange = { vm.toggle(p) }, modifier = Modifier.tvFocus(RoundedCornerShape(16.dp)))
                    }
                }
            }
        }
    }
}
