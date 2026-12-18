package com.iptvdoom.app.ui.screens.movie

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.MetadataRepository
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.domain.integrations.MediaMetadata
import com.iptvdoom.app.domain.integrations.TrackingService
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.usecase.BuildPlaybackRequestUseCase
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.screens.discover.ListStreamsContent
import com.iptvdoom.app.ui.screens.discover.ListStreamsViewModel
import com.iptvdoom.app.ui.screens.discover.ListTitleQuery
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.formatDuration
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
import javax.inject.Inject

data class MovieUi(
    val channel: Channel,
    val meta: MediaMetadata?,
    val metaError: String?,
    val resumeMs: Long?,
    val tracked: Boolean,
    val metaDone: Boolean = false,
)

@HiltViewModel
class MovieDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val metadata: MetadataRepository,
    private val tracking: TrackingService,
    val buildRequest: BuildPlaybackRequestUseCase,
    private val omdb: com.iptvdoom.app.data.integrations.omdb.OmdbProvider,
) : ViewModel() {
    private val key: String = savedState["key"] ?: ""
    private val _rotten = MutableStateFlow<String?>(null)
    val rotten: StateFlow<String?> = _rotten.asStateFlow()
    private val _ui = MutableStateFlow<MovieUi?>(null)
    val ui: StateFlow<MovieUi?> = _ui.asStateFlow()

    val isFavorite = channels.favoriteKeys().map { key in it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init { load(false) }

    fun load(force: Boolean) {
        viewModelScope.launch {
            val c = channels.get(key) ?: return@launch
            // Mostrar ya lo que hay en la lista; la ficha llega después
            if (_ui.value == null) _ui.value = MovieUi(c, null, null, channels.resumePosition(c.key), false)
            var error: String? = null
            val meta = runCatching { metadata.forItem(c.key, c.name, MediaKind.MOVIE, force) }
                .getOrElse { error = it.toUserMessage(); null }
            val tracked = meta != null && (meta.tmdbId != null || meta.imdbId != null) && tracking.isConnected()
            _ui.value = MovieUi(c, meta, error, channels.resumePosition(c.key), tracked, metaDone = true)
            meta?.imdbId?.let { _rotten.value = omdb.rottenTomatoes(it) }
        }
    }

    fun toggleFavorite() { viewModelScope.launch { channels.toggleFavorite(key) } }
}

/** Ficha de película: póster, sinopsis (TMDb/OMDb), reanudar y favorito. */
@Composable
fun MovieDetailScreen(main: MainViewModel, onBack: () -> Unit) {
    val vm: MovieDetailViewModel = hiltViewModel()
    val state by vm.ui.collectAsState()
    val fav by vm.isFavorite.collectAsState()
    val ui = state ?: run { LoadingBox(); return }
    val meta = ui.meta
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }
    // También busca la película en Torrentio y Comet (TorBox y Real-Debrid)
    val streamsVm: ListStreamsViewModel = hiltViewModel()
    LaunchedEffect(ui.metaDone) {
        if (!ui.metaDone || streamsVm.query.value != null) return@LaunchedEffect
        // Listas M3U que traen episodios sueltos ("Serie S01E02" / "Serie 1x02")
        val ep = EPISODE_RE.find(ui.channel.name)
        val q = if (ep != null) {
            val show = ui.channel.name.substring(0, ep.range.first).trim(' ', '-', '|', ':')
            ListTitleQuery(
                key = "show:$show", rawTitle = show.ifBlank { ui.channel.name }, kind = MediaKind.SERIES,
                knownImdb = null, displayTitle = show.ifBlank { ui.channel.name }, poster = ui.channel.logo,
                season = (ep.groups[1] ?: ep.groups[3])?.value?.toIntOrNull(),
                episode = (ep.groups[2] ?: ep.groups[4])?.value?.toIntOrNull(),
            )
        } else ListTitleQuery(
            key = ui.channel.key, rawTitle = ui.channel.name, kind = MediaKind.MOVIE,
            knownImdb = meta?.imdbId, displayTitle = meta?.title ?: ui.channel.name,
            poster = meta?.posterUrl ?: ui.channel.logo,
        )
        streamsVm.load(q)
    }

    Box(Modifier.fillMaxSize()) {
        // Fondo con la imagen de la película
        (meta?.backdropUrl ?: meta?.posterUrl ?: ui.channel.logo)?.let {
            AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.35f)
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background, Color.Transparent))
            )
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                AsyncImage(
                    model = meta?.posterUrl ?: ui.channel.logo, contentDescription = ui.channel.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.width(180.dp).height(270.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(meta?.title ?: ui.channel.name, style = MaterialTheme.typography.headlineMedium)
                    val facts = listOfNotNull(
                        meta?.year?.toString(),
                        meta?.runtimeMinutes?.let { "${it} min" },
                        meta?.rating?.let { "★ %.1f".format(it) } ?: ui.channel.rating?.let { "★ $it" },
                        com.iptvdoom.app.data.integrations.omdb.rottenLabel(vm.rotten.collectAsState().value),
                        meta?.genres,
                    )
                    if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = MaterialTheme.colorScheme.secondary)
                    Text(
                        meta?.overview ?: ui.channel.plot ?: "Sin sinopsis.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    meta?.let { Text("Ficha: ${it.source.label}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    ui.metaError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    if (ui.tracked) Text("Trakt registrará esta película al verla.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(
                            onClick = { main.play(vm.buildRequest.forMovie(ui.channel, meta)) },
                            modifier = Modifier.focusRequester(playFocus).tvFocus(RoundedCornerShape(24.dp)),
                        ) {
                            Icon(Icons.Default.PlayArrow, null)
                            Text(ui.resumeMs?.let { " Reanudar (${formatDuration(it)})" } ?: " Reproducir")
                        }
                        OutlinedButton(onClick = vm::toggleFavorite, modifier = Modifier.tvFocus(RoundedCornerShape(24.dp))) {
                            Icon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null)
                            Text(if (fav) " En favoritos" else " Favorito")
                        }
                        if (ui.metaError != null || meta == null) OutlinedButton(
                            onClick = { vm.load(true) }, modifier = Modifier.tvFocus(RoundedCornerShape(24.dp)),
                        ) { Text("Buscar ficha") }
                    }
                }
            }
            Text(
                "Enlaces de Torrentio y Comet (TorBox y Real-Debrid)",
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            ListStreamsContent(streamsVm, main)
        }
    }
}

private val EPISODE_RE = Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,3})\b|\b(\d{1,2})x(\d{1,3})\b""")
