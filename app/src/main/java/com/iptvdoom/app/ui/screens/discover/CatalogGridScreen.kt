package com.iptvdoom.app.ui.screens.discover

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.ContentHub
import com.iptvdoom.app.domain.integrations.CatalogFilter
import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * "Ver todo" de un catálogo: cuadrícula con carga infinita (página a página)
 * y filtros (género, año, orden) si el catálogo los admite.
 */
@HiltViewModel
class CatalogGridViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val hub: ContentHub,
) : ViewModel() {
    private val sourceId: String = savedState["source"] ?: ""
    private val type: String = savedState["type"] ?: ""
    private val catalogId: String = savedState["catalog"] ?: ""

    private var source: ContentSource? = null
    private val _ref = MutableStateFlow<CatalogRef?>(null)
    val ref: StateFlow<CatalogRef?> = _ref.asStateFlow()

    private val _items = MutableStateFlow<List<MetaPreview>>(emptyList())
    val items: StateFlow<List<MetaPreview>> = _items.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _end = MutableStateFlow(false)
    val end: StateFlow<Boolean> = _end.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _filters = MutableStateFlow<Map<String, String>>(emptyMap())
    val filters: StateFlow<Map<String, String>> = _filters.asStateFlow()

    private var job: Job? = null
    private val seen = HashSet<String>()
    /** Duplicados entre páginas (pasa en listas que cambian mientras se recorren). */
    private var skippedDuplicates = 0

    init {
        viewModelScope.launch {
            val s = hub.activeSources().firstOrNull { it.sourceId == sourceId }
            source = s
            _ref.value = s?.catalogs()?.firstOrNull { it.type == type && it.id == catalogId }
            if (_ref.value == null) _error.value = "El catálogo ya no está disponible" else loadMore()
        }
    }

    fun setFilter(name: String, value: String?) {
        _filters.value = if (value == null) _filters.value - name else _filters.value + (name to value)
        job?.cancel()
        seen.clear()
        skippedDuplicates = 0
        _items.value = emptyList()
        _end.value = false
        _error.value = null
        _loading.value = false
        loadMore()
    }

    /** Carga la página siguiente (skip = elementos ya cargados). */
    fun loadMore() {
        val s = source ?: return
        val r = _ref.value ?: return
        if (_loading.value || _end.value) return
        _loading.value = true
        job = viewModelScope.launch {
            runCatching { s.catalog(r, filters = _filters.value, skip = _items.value.size + skippedDuplicates) }
                .onSuccess { page ->
                    val fresh = page.filter { seen.add(it.id) }
                    skippedDuplicates += page.size - fresh.size
                    if (page.isEmpty()) _end.value = true
                    _items.value = _items.value + fresh
                }
                .onFailure { _error.value = it.toUserMessage() }
            _loading.value = false
        }
    }

}

@Composable
fun CatalogGridScreen(onOpen: (MetaPreview) -> Unit, onBack: () -> Unit) {
    val vm: CatalogGridViewModel = hiltViewModel()
    val ref by vm.ref.collectAsState()
    val metas by vm.items.collectAsState()
    val loading by vm.loading.collectAsState()
    val end by vm.end.collectAsState()
    val error by vm.error.collectAsState()
    val filters by vm.filters.collectAsState()
    val grid = rememberLazyGridState()

    // Pedir la página siguiente al acercarse al final (scroll infinito)
    val nearEnd by remember {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= grid.layoutInfo.totalItemsCount - 12
        }
    }
    LaunchedEffect(nearEnd, metas.size) { if (nearEnd) vm.loadMore() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            Column(Modifier.weight(1f)) {
                Text(ref?.name ?: "Catálogo", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${ref?.sourceName.orEmpty()} · ${metas.size} títulos" + if (end) "" else " (desliza para cargar más)",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        ref?.filters?.takeIf { it.isNotEmpty() }?.let { list ->
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list) { f -> FilterDropdown(f, filters[f.name]) { vm.setFilter(f.name, it) } }
            }
        }
        when {
            ref == null && error == null -> LoadingBox()
            metas.isEmpty() && error != null -> EmptyState("Error", error!!)
            metas.isEmpty() && end -> EmptyState("Sin resultados", "Prueba con otros filtros.")
            metas.isEmpty() -> LoadingBox()
            else -> LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(130.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(metas, key = { _, m -> m.id }) { _, m -> GridPoster(m) { onOpen(m) } }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        when {
                            loading -> CircularProgressIndicator()
                            error != null -> TextButton(onClick = vm::loadMore) { Text("$error · Reintentar") }
                            end -> Text("Fin del catálogo", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterDropdown(f: CatalogFilter, selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = f.options.firstOrNull { it.first == selected }?.second
    Box {
        FilterChip(
            selected = selected != null, onClick = { open = true },
            label = { Text(label?.let { "${f.label}: $it" } ?: f.label) },
            modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Todos") }, onClick = { onSelect(null); open = false })
            f.options.forEach { (value, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(value); open = false })
            }
        }
    }
}

@Composable
private fun GridPoster(m: MetaPreview, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.tvFocus(shape, 1.06f).clip(shape).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (m.poster != null) AsyncImage(m.poster, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(m.name, Modifier.align(Alignment.Center).padding(6.dp), color = MaterialTheme.colorScheme.primary)
            m.rating?.let {
                Text(
                    "★ $it", style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                        .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp),
                    color = androidx.compose.ui.graphics.Color.Black,
                )
            }
        }
        Text(
            listOfNotNull(m.name, m.releaseInfo?.let { "($it)" }).joinToString(" "),
            Modifier.padding(4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
        )
    }
}
