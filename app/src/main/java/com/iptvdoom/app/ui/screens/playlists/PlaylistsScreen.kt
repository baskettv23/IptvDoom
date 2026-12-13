package com.iptvdoom.app.ui.screens.playlists

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.EpgRepository
import com.iptvdoom.app.data.repository.ImportProgress
import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Playlist
import com.iptvdoom.app.domain.model.PlaylistType
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class PlaylistsViewModel @Inject constructor(
    private val repo: PlaylistRepository,
    private val epg: EpgRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    val playlists = repo.observePlaylists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val activeId = settings.settings.map { it.activePlaylistId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), -1L)

    /** Progreso de importación/actualización en curso (null = inactivo). */
    private val _progress = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = _progress.asStateFlow()

    private fun launchImport(onDone: (String) -> Unit, success: String, block: suspend () -> Unit) {
        if (_progress.value != null) return
        _progress.value = ImportProgress("Preparando…", 0)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess {
                    onDone(success)
                    // Tras cargar canales, intentar descargar la EPG en segundo plano
                    launch { runCatching { epg.refreshAll() } }
                }
                .onFailure { onDone(it.toUserMessage()) }
            _progress.value = null
        }
    }

    private val report: (ImportProgress) -> Unit = { _progress.value = it }

    fun addUrl(name: String, url: String, epgUrl: String, ua: String, onDone: (String) -> Unit) =
        launchImport(onDone, "Lista añadida") { repo.addM3uUrl(name, url, epgUrl, ua, report) }

    fun addFile(name: String, uri: Uri, onDone: (String) -> Unit) =
        launchImport(onDone, "Lista añadida") { repo.addM3uFile(name, uri, report) }

    fun addXtream(name: String, server: String, user: String, pass: String, onDone: (String) -> Unit) =
        launchImport(onDone, "Cuenta Xtream añadida") { repo.addXtream(name, server, user, pass, report) }

    fun refresh(p: Playlist, onDone: (String) -> Unit) =
        launchImport(onDone, "«${p.name}» actualizada") { repo.refresh(p.id, report) }

    fun delete(p: Playlist) { viewModelScope.launch { repo.delete(p.id) } }
    fun activate(p: Playlist) { viewModelScope.launch { settings.setActivePlaylist(p.id) } }
    fun edit(p: Playlist, name: String, epgUrl: String) { viewModelScope.launch { repo.rename(p.id, name, epgUrl) } }
}

private val updatedFmt = SimpleDateFormat("d MMM HH:mm", Locale.forLanguageTag("es"))

@Composable
fun PlaylistsScreen(main: MainViewModel) {
    val vm: PlaylistsViewModel = hiltViewModel()
    val playlists by vm.playlists.collectAsState()
    val activeId by vm.activeId.collectAsState()
    val progress by vm.progress.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Playlist?>(null) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Listas", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Añadir") },
                modifier = Modifier.tvFocus(RoundedCornerShape(16.dp)),
            )
        }
        progress?.let { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp))
                Text(if (p.count > 0) "${p.stage} ${p.count}" else p.stage)
            }
        }
        val list = playlists
        when {
            list == null -> Unit
            list.isEmpty() -> EmptyState(
                "Sin listas",
                "Añade tu lista M3U por URL o archivo, o tu cuenta Xtream Codes.\n" +
                    "IptvDoom es solo un reproductor: no incluye canales ni contenido.",
            )
            else -> LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { p ->
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable { vm.activate(p) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = p.id == activeId, onClick = { vm.activate(p) })
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when (p.type) {
                                    PlaylistType.M3U_URL -> "M3U (URL)"; PlaylistType.M3U_FILE -> "M3U (archivo)"; PlaylistType.XTREAM -> "Xtream Codes"
                                } + " · ${p.channelCount} elementos" +
                                    (if (p.lastUpdated > 0) " · ${updatedFmt.format(Date(p.lastUpdated))}" else "") +
                                    (if (p.epgUrl != null) " · EPG" else ""),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        IconButton(onClick = { vm.refresh(p, main::message) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar") }
                        IconButton(onClick = { editing = p }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Edit, "Editar") }
                        IconButton(onClick = { deleting = p }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Eliminar") }
                    }
                }
            }
        }
    }

    if (showAdd) AddPlaylistDialog(
        onDismiss = { showAdd = false },
        onUrl = { n, u, e, ua -> vm.addUrl(n, u, e, ua, main::message); showAdd = false },
        onFile = { n, uri -> vm.addFile(n, uri, main::message); showAdd = false },
        onXtream = { n, s, u, pw -> vm.addXtream(n, s, u, pw, main::message); showAdd = false },
    )

    editing?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        var epg by remember(p.id) { mutableStateOf(p.epgUrl.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Editar lista") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true)
                    OutlinedTextField(epg, { epg = it }, label = { Text("URL de EPG (XMLTV)") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { vm.edit(p, name, epg); editing = null }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } },
        )
    }

    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Eliminar «${p.name}»?") },
            text = { Text("Se borrarán sus canales. Los favoritos de esta lista dejarán de aparecer.") },
            confirmButton = { TextButton(onClick = { vm.delete(p); deleting = null }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

/** Diálogo para añadir una lista: URL M3U, archivo local o Xtream Codes. */
@Composable
private fun AddPlaylistDialog(
    onDismiss: () -> Unit,
    onUrl: (String, String, String, String) -> Unit,
    onFile: (String, Uri) -> Unit,
    onXtream: (String, String, String, String) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var ua by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var fileUri by remember { mutableStateOf<Uri?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir lista") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TabRow(selectedTabIndex = tab) {
                    listOf("URL", "Archivo", "Xtream").forEachIndexed { i, t ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Nombre (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                when (tab) {
                    0 -> {
                        OutlinedTextField(
                            url, { url = it.trim() }, label = { Text("URL de la lista M3U/M3U8") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            epg, { epg = it.trim() }, label = { Text("URL de EPG (opcional)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(ua, { ua = it }, label = { Text("User-Agent (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    1 -> {
                        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Text(fileUri?.lastPathSegment ?: "Elegir archivo .m3u / .m3u8")
                        }
                    }
                    else -> {
                        OutlinedTextField(
                            server, { server = it.trim() }, label = { Text("Servidor (http://host:puerto)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(user, { user = it.trim() }, label = { Text("Usuario") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            pass, { pass = it.trim() }, label = { Text("Contraseña") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Text(
                    "Usa solo listas y cuentas a las que tengas derecho de acceso.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (tab) {
                        0 -> onUrl(name, url, epg, ua)
                        1 -> fileUri?.let { onFile(name, it) }
                        else -> onXtream(name, server, user, pass)
                    }
                },
                enabled = when (tab) {
                    0 -> url.isNotBlank()
                    1 -> fileUri != null
                    else -> server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()
                },
            ) { Text("Cargar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
