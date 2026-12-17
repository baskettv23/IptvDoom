package com.iptvdoom.app.ui.screens.discover

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.integrations.ListTitleStreams
import com.iptvdoom.app.data.integrations.ResolvedStream
import com.iptvdoom.app.data.integrations.StreamResolver
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Qué se busca: la película o un episodio concreto de una serie de la lista. */
data class ListTitleQuery(
    val key: String,
    val rawTitle: String,
    val kind: MediaKind,
    val knownImdb: String?,
    val displayTitle: String,
    val poster: String?,
    val season: Int? = null,
    val episode: Int? = null,
) {
    val label: String get() = if (season != null && episode != null) "$displayTitle · T${season}E$episode" else displayTitle
}

sealed interface ListStreamsState {
    data object Idle : ListStreamsState
    data class Loading(val message: String) : ListStreamsState
    data class Loaded(val ui: StreamsUi) : ListStreamsState
    data class Error(val message: String) : ListStreamsState
}

/** Enlaces de Torrentio y Comet (TorBox y Real-Debrid) para títulos de la lista IPTV. */
@HiltViewModel
class ListStreamsViewModel @Inject constructor(
    private val finder: ListTitleStreams,
    private val resolver: StreamResolver,
) : ViewModel() {
    private val _state = MutableStateFlow<ListStreamsState>(ListStreamsState.Idle)
    val state: StateFlow<ListStreamsState> = _state.asStateFlow()
    private val _query = MutableStateFlow<ListTitleQuery?>(null)
    val query: StateFlow<ListTitleQuery?> = _query.asStateFlow()
    private val _resolving = MutableStateFlow<String?>(null)
    val resolving: StateFlow<String?> = _resolving.asStateFlow()

    private var loadJob: Job? = null
    private var resolveJob: Job? = null
    private var imdb: String? = null
    private var streamType = "movie"
    private var streamId = ""

    fun load(q: ListTitleQuery) {
        loadJob?.cancel()
        _query.value = q
        loadJob = viewModelScope.launch {
            _state.value = ListStreamsState.Loading("Buscando «${q.displayTitle}» en IMDb…")
            runCatching {
                val id = finder.imdbId(q.key, q.rawTitle, q.kind, q.knownImdb)
                imdb = id
                _state.value = ListStreamsState.Loading("Consultando Torrentio y Comet (TorBox y Real-Debrid)…")
                finder.streams(id, q.kind, q.season, q.episode)
            }.onSuccess { f ->
                streamType = f.type; streamId = f.id
                _state.value = ListStreamsState.Loaded(StreamsUi(f.ranked.streams, f.ranked.hiddenOversized, f.errors))
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                _state.value = ListStreamsState.Error(it.toUserMessage())
            }
        }
    }

    fun close() { loadJob?.cancel(); _query.value = null; _state.value = ListStreamsState.Idle }

    fun play(option: StreamOption, main: MainViewModel, context: Context) {
        val q = _query.value ?: return
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            _resolving.value = "Preparando…"
            runCatching { resolver.resolve(option) { _resolving.value = it } }
                .onSuccess { r ->
                    when (r) {
                        is ResolvedStream.OpenExternally -> runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { main.message("No hay ninguna app para abrir este enlace") }
                        is ResolvedStream.Playable -> {
                            val id = imdb
                            val tracking = when {
                                id == null -> null
                                q.season != null && q.episode != null -> TrackedItem.Episode(null, id, q.season, q.episode, q.displayTitle)
                                q.kind == MediaKind.MOVIE -> TrackedItem.Movie(null, id, q.displayTitle)
                                else -> null
                            }
                            main.play(
                                PlaybackRequest(
                                    key = "addon:$streamType:$streamId", title = q.label, url = r.url,
                                    logo = q.poster, isLive = false,
                                    userAgent = r.userAgent, referrer = r.referrer, playlistId = -1, group = null,
                                    subtitle = listOfNotNull(option.sourceName, r.via).joinToString(" · "),
                                    tracking = tracking,
                                )
                            )
                        }
                    }
                }
                .onFailure { main.message(it.toUserMessage()) }
            _resolving.value = null
        }
    }

    fun cancelResolve() { resolveJob?.cancel(); _resolving.value = null }
}

/** Lista de enlaces (se usa dentro de la ficha de película o del diálogo de episodio). */
@Composable
fun ListStreamsContent(vm: ListStreamsViewModel, main: MainViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val s = state) {
            ListStreamsState.Idle -> Unit
            is ListStreamsState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 10.dp)); Text(s.message)
            }
            is ListStreamsState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
            is ListStreamsState.Loaded -> {
                val r = s.ui
                if (r.errors.isNotEmpty()) {
                    var showErrors by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { showErrors = !showErrors }, modifier = Modifier.tvFocus(RoundedCornerShape(12.dp))) {
                        Text("${r.errors.size} fuentes sin enlaces o con error " + if (showErrors) "▲" else "▼",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (showErrors) r.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                }
                if (r.hiddenOversized > 0) Text(
                    "${r.hiddenOversized} enlaces 4K ocultos por superar el tamaño máximo (Ajustes › Streams).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
                if (r.streams.isEmpty()) Text("Torrentio y Comet no tienen enlaces para este título.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                // De 20 en 20 para no congelar la TV con cientos de filas
                var shown by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(20) }
                r.streams.take(shown).forEach { ranked -> StreamOptionRow(ranked) { vm.play(ranked.option, main, context) } }
                if (r.streams.size > shown) androidx.compose.material3.OutlinedButton(
                    onClick = { shown += 20 },
                    modifier = Modifier.fillMaxWidth().tvFocus(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                ) { Text("Ver más enlaces (${r.streams.size - shown})") }
            }
        }
    }
    ResolvingDialog(vm)
}

/** Diálogo con los enlaces de un episodio. */
@Composable
fun ListStreamsDialog(vm: ListStreamsViewModel, main: MainViewModel) {
    val q by vm.query.collectAsState()
    val query = q ?: return
    AlertDialog(
        onDismissRequest = vm::close,
        title = { Text("Torrentio y Comet · ${query.label}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) { ListStreamsContent(vm, main) }
        },
        confirmButton = { TextButton(onClick = vm::close, modifier = Modifier.tvFocus()) { Text("Cerrar") } },
    )
}

@Composable
private fun ResolvingDialog(vm: ListStreamsViewModel) {
    val resolving by vm.resolving.collectAsState()
    resolving?.let { msg ->
        AlertDialog(
            onDismissRequest = vm::cancelResolve,
            title = { Text("Preparando stream") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text(msg) } },
            confirmButton = { TextButton(onClick = vm::cancelResolve) { Text("Cancelar") } },
        )
    }
}

/** Botón pequeño para buscar un episodio en Torrentio y Comet. */
@Composable
fun TorrentioCometButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.tvFocus(RoundedCornerShape(20.dp))) { Text("TB · RD") }
}
