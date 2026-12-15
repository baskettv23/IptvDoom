package com.iptvdoom.app.ui.screens.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.iptvdoom.app.data.integrations.nuvio.NuvioCollection
import com.iptvdoom.app.data.integrations.nuvio.NuvioCollectionsRepository
import com.iptvdoom.app.data.integrations.nuvio.NuvioFolder
import com.iptvdoom.app.data.integrations.nuvio.NuvioSource
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/** Estado de una fila: elementos cargados, página siguiente y error. */
data class RowState(
    val items: List<MetaPreview> = emptyList(),
    val nextPage: Int = 1,
    val loading: Boolean = false,
    val done: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class CollectionFolderViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: NuvioCollectionsRepository,
) : ViewModel() {
    private val collectionId: String = savedState.get<String>("collection").orEmpty()
    private val folderId: String = savedState.get<String>("folder").orEmpty()
    private val _folder = MutableStateFlow<Pair<NuvioCollection, NuvioFolder>?>(null)
    val folder: StateFlow<Pair<NuvioCollection, NuvioFolder>?> = _folder.asStateFlow()
    private val _missing = MutableStateFlow(false)
    val missing: StateFlow<Boolean> = _missing.asStateFlow()
    val rows = mutableStateMapOf<String, RowState>()
    /** No saturar TMDb: una carpeta puede tener muchas filas. */
    private val gate = Semaphore(4)

    init {
        viewModelScope.launch {
            repo.load()
            val f = repo.folder(collectionId, folderId)
            _folder.value = f
            _missing.value = f == null
        }
    }

    fun loadMore(source: NuvioSource) {
        val st = rows[source.id] ?: RowState()
        if (st.loading || st.done) return
        rows[source.id] = st.copy(loading = true, error = null)
        viewModelScope.launch {
            gate.withPermit {
                runCatching { repo.items(source, st.nextPage) }
                    .onSuccess { page ->
                        val merged = (st.items + page).distinctBy { it.type + "/" + it.id }
                        rows[source.id] = st.copy(
                            items = merged, nextPage = st.nextPage + 1, loading = false,
                            done = page.isEmpty() || st.nextPage >= 10,
                        )
                    }
                    .onFailure { rows[source.id] = st.copy(loading = false, error = it.toUserMessage()) }
            }
        }
    }
}

/**
 * Una carpeta de colección: fondo y logo arriba y una fila por cada fuente.
 * Las filas se cargan al aparecer y piden más páginas al llegar al final.
 */
@Composable
fun CollectionFolderScreen(onBack: () -> Unit, onOpen: (MetaPreview) -> Unit) {
    val vm: CollectionFolderViewModel = hiltViewModel()
    val pair by vm.folder.collectAsState()
    val missing by vm.missing.collectAsState()
    val current = pair
    when {
        missing -> EmptyState("Carpeta no encontrada", "Puede que hayas quitado esta colección.")
        current == null -> LoadingBox()
        else -> {
            val folder = current.second
            Box(Modifier.fillMaxSize()) {
                (folder.heroBackdrop ?: folder.cover)?.let {
                    AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.28f)
                }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background, Color.Transparent))))
                LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                            if (folder.logo != null) AsyncImage(folder.logo, folder.title, contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart, modifier = Modifier.height(90.dp).fillMaxWidth(0.6f))
                            else Text(folder.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            Text(current.first.title, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (folder.sources.isEmpty()) item {
                        Text("Esta carpeta no tiene filas.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(folder.sources, key = { it.id }) { src -> SourceRow(vm, src, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(vm: CollectionFolderViewModel, src: NuvioSource, onOpen: (MetaPreview) -> Unit) {
    val st = vm.rows[src.id] ?: RowState()
    LaunchedEffect(src.id) { if (st.items.isEmpty() && !st.done) vm.loadMore(src) }
    // Fila vacía al terminar: no ocupar espacio
    if (st.done && st.items.isEmpty() && st.error == null) return
    Column {
        Text(
            src.title + if (src.type == "series") "  ·  Series" else "",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        st.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp).clickable { vm.loadMore(src) })
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(st.items, key = { it.type + "/" + it.id }) { m ->
                PosterCard(m) { onOpen(m) }
                // Al acercarse al final, pedir la siguiente página
                if (m.id == st.items.getOrNull(st.items.size - 4)?.id) LaunchedEffect(st.items.size) { vm.loadMore(src) }
            }
            if (st.loading) item {
                Box(Modifier.width(110.dp).aspectRatio(2f / 3f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun PosterCard(m: MetaPreview, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.width(118.dp).tvFocus(shape, 1.07f).clip(shape).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (m.poster != null) AsyncImage(m.poster, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(m.name, Modifier.align(Alignment.Center).padding(6.dp), fontWeight = FontWeight.Bold, maxLines = 3)
            m.rating?.let {
                Text(
                    "★ $it", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Text(
            m.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
        m.releaseInfo?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        }
    }
}
