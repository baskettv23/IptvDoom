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
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.data.integrations.stremio.AddonRepository
import com.iptvdoom.app.data.integrations.stremio.TorrentioPreset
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
class AddonsViewModel @Inject constructor(
    val repo: AddonRepository,
    private val torrentio: TorrentioPreset,
) : ViewModel() {
    val installed = repo.installed.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun install(url: String, onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching { repo.install(url) }
                .onSuccess { onResult("Instalado: ${it.name} ${it.version}") }
                .onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    /** Instala (o reinstala) Torrentio con idioma, tamaño y clave debrid de la app. */
    fun installTorrentio(onResult: (String) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            runCatching {
                val preset = torrentio.build()
                // Quitar configuraciones anteriores de Torrentio para no duplicar
                installed.value.filter { it.entity.transportUrl.contains("torrentio.strem.fun") }
                    .forEach { repo.remove(it.entity.transportUrl) }
                repo.install(preset.url)
                preset
            }.onSuccess { p ->
                onResult(
                    "Torrentio configurado: prioridad latino y máx. tamaño aplicado" +
                        (p.debrid?.let { " · con $it" } ?: " · sin debrid: configura Real-Debrid o TorBox para reproducir")
                )
            }.onFailure { onResult(it.toUserMessage()) }
            _busy.value = false
        }
    }

    fun remove(a: AddonEntity) { viewModelScope.launch { repo.remove(a.transportUrl) } }
    fun toggle(a: AddonEntity) { viewModelScope.launch { repo.setEnabled(a, !a.enabled) } }
    fun move(a: AddonEntity, d: Int) { viewModelScope.launch { repo.move(a, d) } }

    fun refresh(onResult: (String) -> Unit) {
        _busy.value = true
        viewModelScope.launch {
            val errors = repo.refreshManifests()
            onResult(if (errors.isEmpty()) "Manifiestos actualizados" else errors.joinToString("\n"))
            _busy.value = false
        }
    }
}

/** Gestión de addons del protocolo Stremio (los mismos enlaces que en Stremio o Nuvio). */
@Composable
fun AddonsScreen(main: MainViewModel) {
    val vm: AddonsViewModel = hiltViewModel()
    val installed by vm.installed.collectAsState()
    val busy by vm.busy.collectAsState()
    var url by remember { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Addons", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.refresh(main::message) }, enabled = !busy, modifier = Modifier.tvFocus()) {
                    Icon(Icons.Default.Refresh, "Actualizar manifiestos")
                }
            }
            Text(
                "Compatibles con el protocolo de addons de Stremio: pega la URL del manifiesto (…/manifest.json o stremio://…). " +
                    "Sirven los mismos enlaces que usas en Stremio o Nuvio. Usa solo addons y fuentes a las que tengas derecho.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url, onValueChange = { url = it.trim() }, singleLine = true,
                    label = { Text("URL del manifiesto") }, modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { vm.install(url) { msg -> main.message(msg); if (msg.startsWith("Instalado")) url = "" } },
                    enabled = url.isNotBlank() && !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp)),
                ) { Text("Instalar") }
                if (busy) CircularProgressIndicator()
            }
        }
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Configuración rápida", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Torrentio: se instala con tu idioma prioritario y tamaño máximo (Ajustes › Streams) y tu clave de " +
                            "Real-Debrid o TorBox. Vuelve a pulsarlo si cambias esos ajustes o la clave.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { vm.installTorrentio(main::message) }, enabled = !busy, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("Configurar Torrentio (latino, 4K ≤ tamaño máx.)")
                    }
                    Text(
                        "Comet: su configuración se genera cifrada en su propia página. Desde el móvil abre comet.elfhosted.com/configure, " +
                            "elige tu servicio debrid y su clave, idioma preferido Latino/Spanish y tamaño máximo 20 GB, pulsa «Copy link» " +
                            "y pégalo en Ajustes › Pasar listas con QR (campo Addon). Aunque no lo configures, la app ya pone primero " +
                            "los enlaces latinos y oculta los 4K de más de 20 GB.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        item {
            vm.repo.suggested.forEach { (label, link) ->
                if (installed.none { it.entity.transportUrl == link.removeSuffix("/manifest.json") }) {
                    OutlinedButton(onClick = { vm.install(link, main::message) }, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                        Text("Añadir $label")
                    }
                }
            }
        }
        items(installed, key = { it.entity.transportUrl }) { a ->
            val m = a.manifest
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(m?.logo, a.entity.name, 48.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("${a.entity.name}  ${m?.version.orEmpty()}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            m?.let { mm ->
                                "Ofrece: " + mm.resources.joinToString { r ->
                                    when (r.name) { "catalog" -> "catálogos"; "meta" -> "fichas"; "stream" -> "streams"; "subtitles" -> "subtítulos"; else -> r.name }
                                } + " · " + mm.types.joinToString()
                            } ?: "Manifiesto ilegible: pulsa actualizar",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                        m?.description?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                    }
                    IconButton(onClick = { vm.move(a.entity, -1) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.ArrowUpward, "Subir") }
                    IconButton(onClick = { vm.move(a.entity, +1) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.ArrowDownward, "Bajar") }
                    Switch(checked = a.entity.enabled, onCheckedChange = { vm.toggle(a.entity) }, modifier = Modifier.tvFocus(RoundedCornerShape(16.dp)))
                    IconButton(onClick = { vm.remove(a.entity) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Quitar") }
                }
            }
        }
    }
}
