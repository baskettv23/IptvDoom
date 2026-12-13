package com.iptvdoom.app.ui.screens.sagas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.tmdb.Saga
import com.iptvdoom.app.data.integrations.tmdb.SagaCatalog
import com.iptvdoom.app.data.integrations.tmdb.SagaDetail
import com.iptvdoom.app.data.integrations.tmdb.SagaMovie
import com.iptvdoom.app.data.integrations.tmdb.SagaRepository
import com.iptvdoom.app.ui.MainViewModel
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

sealed interface SagasState {
    data class Loading(val done: Int, val total: Int) : SagasState
    data class Error(val message: String) : SagasState
    data class Loaded(val sagas: List<Saga>) : SagasState
}

@HiltViewModel
class SagasViewModel @Inject constructor(private val repo: SagaRepository) : ViewModel() {
    private val _state = MutableStateFlow<SagasState>(SagasState.Loading(0, 0))
    val state: StateFlow<SagasState> = _state.asStateFlow()

    init { load(false) }

    fun load(force: Boolean) {
        _state.value = SagasState.Loading(0, 0)
        viewModelScope.launch {
            runCatching { repo.sagas(force) { d, t -> _state.value = SagasState.Loading(d, t) } }
                .onSuccess { _state.value = SagasState.Loaded(it) }
                .onFailure { _state.value = SagasState.Error(it.toUserMessage()) }
        }
    }

    fun find(id: Int): Saga? = (state.value as? SagasState.Loaded)?.sagas?.firstOrNull { it.id == id }
}

/** Colecciones de sagas: cuadrícula de pósters con filtro por categoría. */
@Composable
fun SagasScreen(onOpen: (Saga) -> Unit) {
    val vm: SagasViewModel = hiltViewModel()
    val state by vm.state.collectAsState()
    val isTv = rememberIsTv()
    var category by rememberSaveable { mutableStateOf<String?>(null) }

    when (val s = state) {
        is SagasState.Loading -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Cargando colecciones de sagas…", style = MaterialTheme.typography.titleLarge)
            if (s.total > 0) {
                LinearProgressIndicator(progress = { s.done / s.total.toFloat() }, modifier = Modifier.fillMaxWidth(0.6f).padding(vertical = 12.dp))
                Text("${s.done} de ${s.total} (solo la primera vez; luego se guardan)", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else LinearProgressIndicator(Modifier.fillMaxWidth(0.6f).padding(vertical = 12.dp))
        }
        is SagasState.Error -> EmptyState("Sagas", s.message) {
            Button(onClick = { vm.load(true) }, modifier = Modifier.tvFocus()) { Text("Reintentar") }
        }
        is SagasState.Loaded -> Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sagas", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("  ${s.sagas.size} colecciones", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.load(true) }, modifier = Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar sagas") }
            }
            val cats = listOf<String?>(null) + SagaCatalog.categories.filter { c -> s.sagas.any { it.category == c } }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                cats.forEach { c ->
                    FilterChip(
                        selected = category == c, onClick = { category = c },
                        label = { Text(c ?: "Todas") },
                        modifier = Modifier.padding(end = 8.dp).tvFocus(RoundedCornerShape(8.dp)),
                    )
                }
            }
            val list = s.sagas.filter { category == null || it.category == category }.sortedBy { it.name.lowercase() }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (isTv) 124.dp else 130.dp),
                contentPadding = PaddingValues(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(list, key = { it.id }) { saga -> SagaCard(saga) { onOpen(saga) } }
            }
        }
    }
}

@Composable
private fun SagaCard(saga: Saga, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.tvFocus(shape, 1.06f).clip(shape).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (saga.poster != null) AsyncImage(saga.poster, saga.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(saga.name, Modifier.align(Alignment.Center).padding(8.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(saga.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(saga.category, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

// ---------------------------------------------------------------------------
// Ficha de una saga
// ---------------------------------------------------------------------------

sealed interface SagaDetailState {
    data object Loading : SagaDetailState
    data class Error(val message: String) : SagaDetailState
    data class Loaded(val detail: SagaDetail) : SagaDetailState
}

@HiltViewModel
class SagaDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: SagaRepository,
) : ViewModel() {
    private val id: Int = savedState.get<String>("id")?.toIntOrNull() ?: 0
    private val _state = MutableStateFlow<SagaDetailState>(SagaDetailState.Loading)
    val state: StateFlow<SagaDetailState> = _state.asStateFlow()

    init { load() }

    fun load() {
        _state.value = SagaDetailState.Loading
        viewModelScope.launch {
            val known = runCatching { repo.sagas().firstOrNull { it.id == id } }.getOrNull()
            runCatching { repo.detail(id, known) }
                .onSuccess { _state.value = SagaDetailState.Loaded(it) }
                .onFailure { _state.value = SagaDetailState.Error(it.toUserMessage()) }
        }
    }
}

/**
 * Películas de la saga en orden. Si la película está en tu lista IPTV se abre
 * desde ahí; si no, se abre la ficha con los enlaces de Torrentio y Comet.
 */
@Composable
fun SagaDetailScreen(main: MainViewModel, onBack: () -> Unit, onOpenTmdb: (Int) -> Unit) {
    val vm: SagaDetailViewModel = hiltViewModel()
    val state by vm.state.collectAsState()
    when (val s = state) {
        SagaDetailState.Loading -> LoadingBox("Cargando saga…")
        is SagaDetailState.Error -> EmptyState("No se pudo cargar", s.message) {
            Button(onClick = vm::load, modifier = Modifier.tvFocus()) { Text("Reintentar") }
        }
        is SagaDetailState.Loaded -> {
            val d = s.detail
            Box(Modifier.fillMaxSize()) {
                d.saga.backdrop?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.3f) }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background, Color.Transparent))))
                LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                        Text(d.saga.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        val inList = d.movies.count { it.inList != null }
                        Text(
                            "${d.movies.size} películas" + if (inList > 0) "  ·  $inList en tu lista" else "",
                            color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold,
                        )
                        d.overview?.let {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    itemsIndexed(d.movies, key = { _, m -> m.tmdbId }) { i, m ->
                        SagaMovieRow(i + 1, m) {
                            val c = m.inList
                            if (c != null) main.open(c) else onOpenTmdb(m.tmdbId)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SagaMovieRow(n: Int, m: SagaMovie, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().tvFocus(shape, 1.01f).clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$n", Modifier.width(34.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        AsyncImage(
            m.poster, m.title, contentScale = ContentScale.Crop,
            modifier = Modifier.width(64.dp).height(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(m.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                m.year?.let { Text("$it", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold) }
                Text(
                    if (m.inList != null) "  ▶ En tu lista" else "  ☁ Torrentio / Comet",
                    color = if (m.inList != null) Color(0xFF69F0AE) else Color(0xFF40C4FF),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                )
            }
            m.overview?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
