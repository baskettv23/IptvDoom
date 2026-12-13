package com.iptvdoom.app.ui.screens.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.ContentHub
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Resultado de cargar una fila de catálogo. */
data class RowResult(val items: List<MetaPreview>, val error: String?)

@HiltViewModel
class DiscoverViewModel @Inject constructor(private val repo: ContentHub) : ViewModel() {
    private val _rows = MutableStateFlow<List<Pair<ContentSource, CatalogRef>>?>(null)
    val rows: StateFlow<List<Pair<ContentSource, CatalogRef>>?> = _rows.asStateFlow()

    private val _results = MutableStateFlow<List<Pair<CatalogRef, List<MetaPreview>>>?>(null)
    val results: StateFlow<List<Pair<CatalogRef, List<MetaPreview>>>?> = _results.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    /** Filas ya cargadas, para no repetir peticiones al hacer scroll. */
    private val cache = HashMap<String, RowResult>()
    private var searchJob: Job? = null

    init { reload() }

    fun reload() {
        cache.clear()
        viewModelScope.launch {
            // Solo catálogos que se pueden pedir sin parámetros obligatorios
            _rows.value = repo.catalogs().filter { !it.second.requiresExtra }
        }
    }

    suspend fun load(source: ContentSource, ref: CatalogRef): RowResult {
        val key = "${ref.sourceId}|${ref.type}|${ref.id}"
        cache[key]?.let { return it }
        val r = runCatching { source.catalog(ref) }
            .fold({ RowResult(it, null) }, { RowResult(emptyList(), it.toUserMessage()) })
        cache[key] = r
        return r
    }

    fun search(q: String) {
        searchJob?.cancel()
        if (q.trim().length < 2) { _results.value = null; _searching.value = false; return }
        searchJob = viewModelScope.launch {
            delay(400) // esperar a que termine de escribir
            _searching.value = true
            _results.value = repo.search(q.trim())
            _searching.value = false
        }
    }
}

private fun typeLabel(t: String) = when (t) {
    "movie" -> "Películas"; "series" -> "Series"; "channel" -> "Canales"; "tv" -> "TV"; else -> t
}

/** Catálogos de los addons instalados, en filas, con búsqueda global. */
@Composable
fun DiscoverScreen(onOpen: (MetaPreview) -> Unit, onManageAddons: () -> Unit, onSeeAll: (CatalogRef) -> Unit) {
    val vm: DiscoverViewModel = hiltViewModel()
    val rows by vm.rows.collectAsState()
    val results by vm.results.collectAsState()
    val searching by vm.searching.collectAsState()
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { vm.reload() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Explorar", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(end = 16.dp))
            OutlinedTextField(
                value = query, onValueChange = { query = it; vm.search(it) }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Buscar en los addons…") },
                shape = RoundedCornerShape(24.dp), modifier = Modifier.weight(1f),
            )
            if (searching) CircularProgressIndicator(Modifier.padding(start = 8.dp))
        }
        val list = rows
        when {
            list == null -> LoadingBox()
            list.isEmpty() -> EmptyState(
                "Sin catálogos",
                "Añade tu clave de TMDb en Servicios para ver tendencias, populares y estrenos, o instala addons compatibles con Stremio (por ejemplo Cinemeta).",
            ) { Button(onClick = onManageAddons, modifier = Modifier.tvFocus()) { Text("Gestionar addons") } }
            results != null -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                if (results!!.isEmpty() && !searching) item {
                    Text("Sin resultados (solo buscan los catálogos que admiten búsqueda).", Modifier.padding(16.dp))
                }
                items(results!!) { (ref, metas) ->
                    PosterRow("${ref.sourceName} · ${typeLabel(ref.type)}", metas, null, onOpen)
                }
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list) { (source, ref) ->
                    val row by produceState<RowResult?>(null, ref) { value = vm.load(source, ref) }
                    val r = row
                    PosterRow(
                        "${ref.name} · ${typeLabel(ref.type)}  (${ref.sourceName})",
                        r?.items, r?.error, onOpen, onSeeAll = { onSeeAll(ref) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterRow(
    title: String, metas: List<MetaPreview>?, error: String?, onOpen: (MetaPreview) -> Unit,
    onSeeAll: (() -> Unit)? = null,
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(vertical = 4.dp))
            if (onSeeAll != null) TextButton(onClick = onSeeAll, modifier = Modifier.tvFocus(RoundedCornerShape(16.dp))) { Text("Ver todo ›") }
        }
        when {
            error != null -> Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            metas == null -> Box(Modifier.height(60.dp).padding(16.dp)) { CircularProgressIndicator(Modifier.size(24.dp)) }
            metas.isEmpty() -> Text("Vacío", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(metas) { m -> Poster(m) { onOpen(m) } }
            }
        }
    }
}

@Composable
private fun Poster(m: MetaPreview, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.width(if (m.landscape) 200.dp else 120.dp).tvFocus(shape, 1.07f).clip(shape).clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().height(if (m.landscape) 112.dp else 180.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            if (m.poster != null) AsyncImage(m.poster, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(m.name, Modifier.align(Alignment.Center).padding(6.dp), color = MaterialTheme.colorScheme.primary)
        }
        Text(m.name, Modifier.padding(4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}
