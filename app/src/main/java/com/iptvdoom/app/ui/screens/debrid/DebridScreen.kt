package com.iptvdoom.app.ui.screens.debrid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.integrations.IntegrationsRepository
import com.iptvdoom.app.domain.integrations.DebridFile
import com.iptvdoom.app.domain.integrations.DebridItem
import com.iptvdoom.app.domain.integrations.DebridService
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface DebridState {
    data object Loading : DebridState
    data object NoServices : DebridState
    data class Error(val message: String) : DebridState
    data class Loaded(val items: List<DebridItem>) : DebridState
}

@HiltViewModel
class DebridViewModel @Inject constructor(private val repo: IntegrationsRepository) : ViewModel() {
    private val _services = MutableStateFlow<List<DebridService>>(emptyList())
    val services: StateFlow<List<DebridService>> = _services.asStateFlow()
    private val _selected = MutableStateFlow(0)
    val selected: StateFlow<Int> = _selected.asStateFlow()
    private val _state = MutableStateFlow<DebridState>(DebridState.Loading)
    val state: StateFlow<DebridState> = _state.asStateFlow()

    /** Archivos abiertos (id de elemento → archivos). */
    private val _files = MutableStateFlow<Map<String, List<DebridFile>>>(emptyMap())
    val files: StateFlow<Map<String, List<DebridFile>>> = _files.asStateFlow()

    init { reloadServices() }

    fun reloadServices() {
        viewModelScope.launch {
            val list = repo.configuredDebrid()
            _services.value = list
            if (list.isEmpty()) _state.value = DebridState.NoServices else refresh()
        }
    }

    private fun current(): DebridService? = _services.value.getOrNull(_selected.value)

    fun select(i: Int) { _selected.value = i; _files.value = emptyMap(); refresh() }

    fun refresh() {
        val s = current() ?: return
        _state.value = DebridState.Loading
        viewModelScope.launch {
            _state.value = runCatching { DebridState.Loaded(s.list()) }
                .getOrElse { DebridState.Error(it.toUserMessage()) }
        }
    }

    fun toggleFiles(item: DebridItem, onError: (String) -> Unit) {
        if (_files.value.containsKey(item.id)) { _files.value = _files.value - item.id; return }
        val s = current() ?: return
        viewModelScope.launch {
            runCatching { s.files(item) }
                .onSuccess { f -> _files.value = _files.value + (item.id to f) }
                .onFailure { onError(it.toUserMessage()) }
        }
    }

    fun addMagnet(magnet: String, onResult: (String) -> Unit) {
        val s = current() ?: return
        viewModelScope.launch {
            runCatching { s.addMagnet(magnet.trim()) }
                .onSuccess { onResult("Añadido a ${s.id.label}"); refresh() }
                .onFailure { onResult(it.toUserMessage()) }
        }
    }

    fun delete(item: DebridItem, onResult: (String) -> Unit) {
        val s = current() ?: return
        viewModelScope.launch {
            runCatching { s.delete(item) }
                .onSuccess { refresh() }
                .onFailure { onResult(it.toUserMessage()) }
        }
    }

    /** Pide el enlace directo y lo pasa al reproductor. */
    fun play(item: DebridItem, file: DebridFile, main: MainViewModel) {
        val s = current() ?: return
        viewModelScope.launch {
            runCatching { s.streamUrl(item, file) }
                .onSuccess { url ->
                    main.play(
                        PlaybackRequest(
                            key = "debrid:${s.id.name}:${item.id}:${file.id}", title = file.name, url = url,
                            logo = null, isLive = false, userAgent = null, referrer = null,
                            playlistId = -1, group = null, subtitle = s.id.label,
                        )
                    )
                }
                .onFailure { main.message(it.toUserMessage()) }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}

/** Descargas de Real-Debrid / TorBox con reproducción directa. */
@Composable
fun DebridScreen(main: MainViewModel, onOpenServices: () -> Unit) {
    val vm: DebridViewModel = hiltViewModel()
    val services by vm.services.collectAsState()
    val selected by vm.selected.collectAsState()
    val state by vm.state.collectAsState()
    val files by vm.files.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DebridItem?>(null) }

    LaunchedEffect(Unit) { vm.reloadServices() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Nube", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (services.isNotEmpty()) {
                IconButton(onClick = vm::refresh, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar") }
                Button(onClick = { showAdd = true }, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) {
                    Icon(Icons.Default.Add, null); Text(" Magnet")
                }
            }
        }
        if (services.size > 1) TabRow(selectedTabIndex = selected) {
            services.forEachIndexed { i, s ->
                Tab(selected = i == selected, onClick = { vm.select(i) }, text = { Text(s.id.label) }, modifier = Modifier.tvFocus())
            }
        }
        when (val st = state) {
            DebridState.Loading -> LoadingBox()
            DebridState.NoServices -> EmptyState(
                "Sin servicios de nube",
                "Configura Real-Debrid o TorBox en Servicios para ver y reproducir tus descargas.",
            ) { Button(onClick = onOpenServices, modifier = Modifier.tvFocus()) { Text("Ir a Servicios") } }
            is DebridState.Error -> EmptyState("Error", st.message) {
                Button(onClick = vm::refresh, modifier = Modifier.tvFocus()) { Text("Reintentar") }
            }
            is DebridState.Loaded -> if (st.items.isEmpty()) {
                EmptyState("Vacío", "No hay descargas en esta cuenta. Añade un magnet con el botón de arriba.")
            } else LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(st.items, key = { it.id }) { item ->
                    val shape = RoundedCornerShape(12.dp)
                    Column(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)) {
                        Row(
                            Modifier.fillMaxWidth().tvFocus(shape, 1.01f)
                                .clickable(enabled = item.ready) { vm.toggleFiles(item, main::message) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (item.ready) Icons.Default.CloudDone else Icons.Default.CloudDownload, null,
                                tint = if (item.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${item.status} · ${formatSize(item.size)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (!item.ready) LinearProgressIndicator(
                                    progress = { item.progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                )
                            }
                            IconButton(onClick = { deleting = item }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Borrar") }
                        }
                        files[item.id]?.let { list ->
                            val playable = list.filter { it.isVideo }.ifEmpty { list }
                            playable.forEach { f ->
                                Row(
                                    Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(8.dp), 1.01f)
                                        .clickable { vm.play(item, f, main) }.padding(horizontal = 24.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(f.name, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatSize(f.size), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var magnet by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Añadir magnet") },
            text = {
                Column {
                    OutlinedTextField(magnet, { magnet = it }, label = { Text("magnet:?xt=urn:btih:…") }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "Añade solo contenido que tengas derecho a descargar.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.addMagnet(magnet, main::message); showAdd = false }, enabled = magnet.startsWith("magnet:?")) {
                    Text("Añadir")
                }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancelar") } },
        )
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar de la nube?") },
            text = { Text(item.name) },
            confirmButton = { TextButton(onClick = { vm.delete(item, main::message); deleting = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}
