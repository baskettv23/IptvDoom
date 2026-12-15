package com.iptvdoom.app.ui.screens.collections

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.nuvio.NuvioCollection
import com.iptvdoom.app.data.integrations.nuvio.NuvioCollectionsRepository
import com.iptvdoom.app.data.integrations.nuvio.NuvioFolder
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.rememberIsTv
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Colección International Cinema (Kaptain) guardada en el repo, rama colecciones. */
const val BUILT_IN_URL = "https://raw.githubusercontent.com/baskettv23/iptvdoom/colecciones/international-cinema.json"

/** Colecciones listas para un clic (rama colecciones del repo). */
val BUILT_IN = listOf(
    "International Cinema" to BUILT_IN_URL,
    "Film Collections" to "https://raw.githubusercontent.com/baskettv23/iptvdoom/colecciones/film-collections.json",
    "Streaming Services" to "https://raw.githubusercontent.com/baskettv23/iptvdoom/colecciones/streaming-services.json",
)

@HiltViewModel
class CollectionsViewModel @Inject constructor(private val repo: NuvioCollectionsRepository) : ViewModel() {
    val collections: StateFlow<List<NuvioCollection>?> = repo.collections
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init { viewModelScope.launch { runCatching { repo.load() } } }

    private fun run(block: suspend () -> Int) {
        _busy.value = true
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { n -> _message.value = if (n == 1) "Colección importada." else "$n colecciones importadas." }
                .onFailure { _message.value = it.toUserMessage() }
            _busy.value = false
        }
    }

    fun importUri(uri: Uri) = run { repo.importUri(uri) }
    fun importUrl(url: String) = run { repo.importUrl(url) }
    fun delete(id: String) = viewModelScope.launch { repo.delete(id) }
    fun deleteFolder(collectionId: String, index: Int) = viewModelScope.launch { repo.deleteFolder(collectionId, index) }
    fun clearMessage() { _message.value = null }
}

/**
 * Colecciones de Nuvio importadas: cada colección es una fila de carpetas
 * con portada (y GIF al enfocar en la TV). Se importan desde un archivo
 * .json o un enlace, porque el JSON completo no cabe en el portapapeles.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CollectionsScreen(onOpenFolder: (collectionId: String, folderId: String) -> Unit) {
    val vm: CollectionsViewModel = hiltViewModel()
    val collections by vm.collections.collectAsState()
    val message by vm.message.collectAsState()
    val busy by vm.busy.collectAsState()
    var askUrl by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NuvioCollection?>(null) }
    var confirmFolder by remember { mutableStateOf<Triple<NuvioCollection, Int, NuvioFolder>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importUri(uri)
    }
    // La Google TV no trae selector de archivos: en ese caso abrir el enlace
    val openPicker = {
        try { picker.launch(arrayOf("application/json", "text/plain", "*/*")) }
        catch (e: android.content.ActivityNotFoundException) { askUrl = true }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Colecciones", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = openPicker, modifier = Modifier.tvFocus()) { Icon(Icons.Default.FileOpen, "Importar archivo") }
            IconButton(onClick = { askUrl = true }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Link, "Importar enlace") }
        }
        if (busy) LoadingBox("Importando…", Modifier.fillMaxWidth().height(80.dp))
        message?.let {
            Text(it, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(horizontal = 16.dp).clickable { vm.clearMessage() })
        }
        val list = collections
        when {
            list == null -> LoadingBox()
            list.isEmpty() -> EmptyState(
                "Sin colecciones",
                "Toca una colección para añadirla con un clic, o importa otro archivo o enlace.",
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BUILT_IN.forEach { (name, link) ->
                        Button(onClick = { vm.importUrl(link) }, modifier = Modifier.tvFocus()) { Text(name) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = openPicker, modifier = Modifier.tvFocus()) { Text("Importar archivo") }
                    OutlinedButton(onClick = { askUrl = true }, modifier = Modifier.tvFocus()) { Text("Desde enlace") }
                }
                }
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(list.sortedByDescending { it.pinned }.distinctBy { it.id }, key = { it.id }) { c ->
                    CollectionRow(c, onOpen = { f -> onOpenFolder(c.id, f.id) }, onDelete = { confirmDelete = c }, onDeleteFolder = { i, f -> confirmFolder = Triple(c, i, f) })
                }
            }
        }
    }

    if (askUrl) {
        var url by remember { mutableStateOf(BUILT_IN_URL) }
        AlertDialog(
            onDismissRequest = { askUrl = false },
            title = { Text("Importar desde enlace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Listas para un clic:", style = MaterialTheme.typography.labelLarge)
                    BUILT_IN.forEach { (name, link) ->
                        OutlinedButton(onClick = { askUrl = false; vm.importUrl(link) }, modifier = Modifier.fillMaxWidth().tvFocus()) { Text(name) }
                    }
                    OutlinedTextField(url, { url = it }, label = { Text("U otra URL del JSON") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { askUrl = false; vm.importUrl(url) }, enabled = url.startsWith("http")) { Text("Importar") }
            },
            dismissButton = { TextButton(onClick = { askUrl = false }) { Text("Cancelar") } },
        )
    }
    confirmFolder?.let { (c, i, f) ->
        AlertDialog(
            onDismissRequest = { confirmFolder = null },
            title = { Text("Quitar carpeta") },
            text = { Text("¿Quitar \"${f.title}\" de \"${c.title}\"? En Nuvio no se borra.") },
            confirmButton = { TextButton(onClick = { vm.deleteFolder(c.id, i); confirmFolder = null }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { confirmFolder = null }) { Text("Cancelar") } },
        )
    }
    confirmDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Quitar colección") },
            text = { Text("¿Quitar \"${c.title}\" de IptvDoom? En Nuvio no se borra.") },
            confirmButton = { TextButton(onClick = { vm.delete(c.id); confirmDelete = null }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun CollectionRow(
    c: NuvioCollection, onOpen: (NuvioFolder) -> Unit, onDelete: () -> Unit, onDeleteFolder: (Int, NuvioFolder) -> Unit,
) {
    val isTv = rememberIsTv()
    var editing by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${c.folders.size} carpetas", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = { editing = !editing }, modifier = Modifier.tvFocus()) {
                Icon(if (editing) Icons.Default.Check else Icons.Default.Edit, if (editing) "Listo" else "Editar carpetas",
                    tint = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = onDelete, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Delete, "Quitar colección") }
        }
        if (editing) Text(
            "Toca una carpeta para quitarla. Toca ✓ cuando termines.",
            color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(c.folders, key = { _, f -> f.id }) { i, f ->
                FolderTile(f, if (isTv) 1f else 0.85f, editing) { if (editing) onDeleteFolder(i, f) else onOpen(f) }
            }
        }
    }
}

/** Tile de carpeta: portada, GIF al enfocar y logo o nombre encima. */
@Composable
private fun FolderTile(f: NuvioFolder, scale: Float, editing: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val w = (if (f.landscape) 260 else 140) * scale
    Box(
        Modifier.width(w.dp).aspectRatio(if (f.landscape) 16f / 9f else 2f / 3f)
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .tvFocus(shape, 1.07f).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
    ) {
        val image = if (focused && f.focusGif != null) f.focusGif else f.cover ?: f.heroBackdrop
        if (image != null) AsyncImage(image, f.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else f.emoji?.let { Text(it, style = MaterialTheme.typography.displaySmall, modifier = Modifier.align(Alignment.Center)) }
        // La portada de Nuvio ya trae el nombre dibujado cuando hideTitle = true
        if (!f.hideTitle || image == null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))))
            Text(
                f.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
            )
        }
        if (editing) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            Icon(
                Icons.Default.Close, "Quitar", tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.error).padding(4.dp),
            )
        }
    }
}
