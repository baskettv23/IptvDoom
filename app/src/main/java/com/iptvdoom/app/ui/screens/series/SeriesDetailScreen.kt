package com.iptvdoom.app.ui.screens.series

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.iptvdoom.app.data.integrations.MetadataRepository
import com.iptvdoom.app.data.remote.XtreamApi
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.domain.integrations.MediaMetadata
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.Episode
import com.iptvdoom.app.domain.usecase.BuildPlaybackRequestUseCase
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EpisodeAirDate
import com.iptvdoom.app.ui.components.NextEpisodeBanner
import com.iptvdoom.app.ui.components.ArrivalColor
import com.iptvdoom.app.data.integrations.tmdb.SeriesSchedule
import com.iptvdoom.app.data.integrations.tmdb.SeriesScheduleRepository
import com.iptvdoom.app.util.AirDates
import androidx.compose.ui.text.font.FontWeight
import com.iptvdoom.app.ui.screens.discover.ListStreamsDialog
import com.iptvdoom.app.ui.screens.discover.ListStreamsViewModel
import com.iptvdoom.app.ui.screens.discover.ListTitleQuery
import com.iptvdoom.app.ui.screens.discover.TorrentioCometButton
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.formatDuration
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import javax.inject.Inject

sealed interface SeriesState {
    data object Loading : SeriesState
    data class Error(val message: String) : SeriesState
    data class Loaded(
        val series: Channel, val episodes: List<Episode>, val meta: MediaMetadata? = null,
        val schedule: SeriesSchedule? = null,
    ) : SeriesState
}

@HiltViewModel
class SeriesViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val playlists: PlaylistRepository,
    private val xtream: XtreamApi,
    private val metadata: MetadataRepository,
    private val schedules: SeriesScheduleRepository,
    val buildRequest: BuildPlaybackRequestUseCase,
    private val player: com.iptvdoom.app.player.PlayerManager,
    private val omdb: com.iptvdoom.app.data.integrations.omdb.OmdbProvider,
) : ViewModel() {
    private val _rotten = MutableStateFlow<String?>(null)
    val rotten: StateFlow<String?> = _rotten.asStateFlow()
    private val key: String = savedState["key"] ?: ""

    /** Deja en cola el episodio siguiente (y así sucesivamente) para el reproductor. */
    fun queueNext(s: SeriesState.Loaded, ep: com.iptvdoom.app.domain.model.Episode) {
        val ordered = s.episodes.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.number }))
        val i = ordered.indexOfFirst { it.id == ep.id }
        val next = ordered.getOrNull(i + 1) ?: return
        val curKey = buildRequest.forEpisode(s.series, ep, s.meta).key
        player.queueNext(curKey, com.iptvdoom.app.player.NextUp("T${next.season}E${next.number}" + (next.title.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")) {
            queueNext(s, next)
            buildRequest.forEpisode(s.series, next, s.meta)
        })
    }
    private val _state = MutableStateFlow<SeriesState>(SeriesState.Loading)
    val state: StateFlow<SeriesState> = _state.asStateFlow()

    init { load() }

    fun load() {
        _state.value = SeriesState.Loading
        viewModelScope.launch {
            runCatching {
                val (s, eps) = if (com.iptvdoom.app.domain.usecase.M3uSeries.isGroupKey(key)) {
                    // Serie M3U agrupada: los episodios son las entradas sueltas de la lista
                    val (pid, show) = com.iptvdoom.app.domain.usecase.M3uSeries.fromKey(key) ?: throw AppException("Serie no válida.")
                    val entries = channels.channels(pid, com.iptvdoom.app.domain.model.ContentType.SERIES, null, show, null, null).first()
                    val eps = com.iptvdoom.app.domain.usecase.M3uSeries.episodesOf(show, entries)
                    if (eps.isEmpty()) throw AppException("No encontré los episodios de esta serie.")
                    val first = entries.first { e -> eps.any { it.id == e.key } }
                    first.copy(key = key, name = show, streamUrl = "", seriesId = null) to eps
                } else {
                    val s = channels.get(key) ?: throw AppException("La serie ya no existe.")
                    val p = playlists.get(s.playlistId) ?: throw AppException("La lista ya no existe.")
                    val acc = playlists.xtreamAccount(p) ?: throw AppException("Solo disponible en listas Xtream.")
                    s to xtream.seriesEpisodes(acc, s.seriesId ?: 0, p.userAgent)
                }
                // Ficha opcional (TMDb/OMDb): sinopsis, póster e ids para Trakt
                val meta = runCatching { metadata.forItem(s.key, s.name, MediaKind.SERIES) }.getOrNull()
                SeriesState.Loaded(s, eps, meta)
            }.onSuccess { loaded ->
                _state.value = loaded
                loaded.meta?.imdbId?.let { imdb -> launch { _rotten.value = omdb.rottenTomatoes(imdb) } }
                // Fechas de emisión y próximo episodio (TMDb), sin retrasar la lista
                val tmdbId = loaded.meta?.tmdbId ?: return@onSuccess
                runCatching { schedules.schedule(tmdbId, loaded.episodes.map { it.season }.toSet()) }.getOrNull()?.let { sch ->
                    (_state.value as? SeriesState.Loaded)?.let { _state.value = it.copy(schedule = sch) }
                }
            }.onFailure { _state.value = SeriesState.Error(it.toUserMessage()) }
        }
    }
}

/** Ficha de una serie Xtream con selector de temporada y episodios. */
@Composable
fun SeriesDetailScreen(main: MainViewModel, onBack: () -> Unit) {
    val vm: SeriesViewModel = hiltViewModel()
    val state by vm.state.collectAsState()
    val streamsVm: ListStreamsViewModel = hiltViewModel()
    ListStreamsDialog(streamsVm, main)

    when (val s = state) {
        SeriesState.Loading -> LoadingBox("Cargando episodios…")
        is SeriesState.Error -> EmptyState("No se pudo cargar", s.message) {
            Button(onClick = vm::load, modifier = Modifier.tvFocus()) { Text("Reintentar") }
        }
        is SeriesState.Loaded -> {
            val seasons = remember(s.episodes) { s.episodes.map { it.season }.distinct().sorted() }
            var season by remember { mutableStateOf(seasons.firstOrNull() ?: 1) }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocus()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver")
                    }
                    AsyncImage(
                        model = s.meta?.posterUrl ?: s.series.logo, contentDescription = s.series.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(120.dp).height(180.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface),
                    )
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(s.series.name, style = MaterialTheme.typography.headlineMedium)
                        (s.meta?.rating?.let { "%.1f".format(it) } ?: s.series.rating)?.let {
                            Text("★ $it" + (com.iptvdoom.app.data.integrations.omdb.rottenLabel(vm.rotten.collectAsState().value)?.let { r -> "  ·  $r" } ?: "") +
                                (s.meta?.genres?.let { g -> "  ·  $g" } ?: ""), color = MaterialTheme.colorScheme.secondary)
                        }
                        s.schedule?.let { sch ->
                            NextEpisodeBanner(
                                sch.status, sch.nextEpisode?.season, sch.nextEpisode?.episode, sch.nextEpisode?.name, sch.nextEpisode?.airDate,
                                sch.lastEpisode?.season, sch.lastEpisode?.episode, sch.lastEpisode?.airDate,
                            )
                        }
                        (s.meta?.overview ?: s.series.plot)?.let {
                            Text(it, maxLines = 5, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (s.episodes.isEmpty()) {
                    EmptyState("Sin episodios", "El servidor no devolvió episodios para esta serie.")
                    return@Column
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(seasons) { n ->
                        FilterChip(
                            selected = n == season, onClick = { season = n },
                            label = { Text("Temporada $n") },
                            modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)),
                        )
                    }
                }
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.episodes.filter { it.season == season }, key = { it.id }) { ep ->
                        EpisodeRow(
                            ep,
                            airDate = ep.airDate ?: s.schedule?.airDate(ep.season, ep.number),
                            onClick = { vm.queueNext(s, ep); main.play(vm.buildRequest.forEpisode(s.series, ep, s.meta)) },
                            onAddons = {
                                streamsVm.load(
                                    ListTitleQuery(
                                        key = s.series.key, rawTitle = s.series.name, kind = MediaKind.SERIES,
                                        knownImdb = s.meta?.imdbId, displayTitle = s.meta?.title ?: s.series.name,
                                        poster = s.meta?.posterUrl ?: s.series.logo, season = ep.season, episode = ep.number,
                                    )
                                )
                            },
                        )
                    }
                    // Episodios que aún no han salido (o no están en tu lista) con su fecha de llegada
                    val have = s.episodes.filter { it.season == season }.map { it.number }.toSet()
                    val upcoming = s.schedule?.episodes.orEmpty()
                        .filter { it.season == season && it.episode !in have && AirDates.isFuture(it.airDate) }
                        .sortedBy { it.episode }
                    if (upcoming.isNotEmpty()) item {
                        Text("Próximamente", style = MaterialTheme.typography.titleLarge, color = ArrivalColor,
                            modifier = Modifier.padding(top = 10.dp))
                    }
                    items(upcoming, key = { "up${it.season}x${it.episode}" }) { up ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${up.episode}", Modifier.width(40.dp), color = ArrivalColor, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(1f)) {
                                Text(up.name ?: "Episodio ${up.episode}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                EpisodeAirDate(up.airDate)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: Episode, airDate: String?, onClick: () -> Unit, onAddons: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().tvFocus(shape, 1.02f).clip(shape)
            .background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 128.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (ep.image != null) AsyncImage(ep.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text("E${ep.number}", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text("${ep.number}. ${ep.title}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ep.durationSecs?.let { Text(formatDuration(it * 1000), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            ep.plot?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            EpisodeAirDate(airDate)
        }
        // Buscar este episodio en Torrentio y Comet
        TorrentioCometButton(onAddons)
    }
}
