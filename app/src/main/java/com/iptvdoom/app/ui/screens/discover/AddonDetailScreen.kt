package com.iptvdoom.app.ui.screens.discover

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.ResolvedStream
import com.iptvdoom.app.data.integrations.StreamResolver
import com.iptvdoom.app.data.integrations.ContentHub
import com.iptvdoom.app.data.integrations.RankedStream
import com.iptvdoom.app.data.integrations.StreamRanker
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaVideo
import com.iptvdoom.app.domain.integrations.StreamOption
import com.iptvdoom.app.domain.integrations.StreamTarget
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EpisodeAirDate
import com.iptvdoom.app.ui.components.NextEpisodeBanner
import com.iptvdoom.app.util.AirDates
import com.iptvdoom.app.ui.components.LoadingBox
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Streams ya ordenados para la interfaz. */
data class StreamsUi(val streams: List<RankedStream>, val hiddenOversized: Int, val errors: List<String>, val pending: Int = 0)

/** Tope de enlaces que se muestran (más no aporta y hace lenta la pantalla). */
private const val MAX_STREAMS = 250

@HiltViewModel
class AddonDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: ContentHub,
    private val resolver: StreamResolver,
    private val ranker: StreamRanker,
    private val player: com.iptvdoom.app.player.PlayerManager,
    private val profiles: com.iptvdoom.app.data.profiles.ProfileRepository,
    private val omdb: com.iptvdoom.app.data.integrations.omdb.OmdbProvider,
    torrent: com.iptvdoom.app.data.torrent.TorrentStreamer,
    private val tmdb: com.iptvdoom.app.data.integrations.tmdb.TmdbProvider,
) : ViewModel() {
    val torrentProgress = torrent.progress

    /** IMDb del título cuando la ficha llegó con id de TMDb (Torrentio, Comet… solo aceptan "tt…"). */
    private var imdbCache: String? = null

    private suspend fun imdbId(): String? {
        streamId().takeIf { it.startsWith("tt") }?.let { return it.substringBefore(':') }
        imdbCache?.let { return it }
        val tmdbId = Regex("""^tmdb:(\d+)""").find(_meta.value?.id ?: id)?.groupValues?.get(1)
            ?: Regex("""^tmdb:(\d+)""").find(id)?.groupValues?.get(1) ?: return null
        val kind = if (type == "movie") "movie" else "tv"
        return runCatching { tmdb.request("/$kind/$tmdbId/external_ids", emptyMap()).optString("imdb_id") }
            .getOrNull()?.takeIf { it.startsWith("tt") }?.also { imdbCache = it }
    }

    /**
     * Id con el que se piden los enlaces: se pasa de TMDb a IMDb
     * ("tmdb:123" → "tt…", "tmdb:123:1:2" → "tt…:1:2") para que respondan todos los addons.
     */
    private suspend fun streamIdFor(video: MetaVideo?): String {
        val raw = video?.id ?: streamId()
        if (!raw.startsWith("tmdb:")) return raw
        val imdb = imdbId() ?: return raw
        val rest = raw.removePrefix("tmdb:").substringAfter(':', "")
        return if (rest.isEmpty()) imdb else "$imdb:$rest"
    }
    private val _rotten = MutableStateFlow<String?>(null)
    val rotten: StateFlow<String?> = _rotten.asStateFlow()
    val type: String = savedState["type"] ?: "movie"
    val id: String = savedState["id"] ?: ""

    private val _meta = MutableStateFlow<MetaDetail?>(null)
    val meta: StateFlow<MetaDetail?> = _meta.asStateFlow()
    private val _metaError = MutableStateFlow<String?>(null)
    val metaError: StateFlow<String?> = _metaError.asStateFlow()
    private val _loadingMeta = MutableStateFlow(true)
    val loadingMeta: StateFlow<Boolean> = _loadingMeta.asStateFlow()

    private val _season = MutableStateFlow<Int?>(null)
    val season: StateFlow<Int?> = _season.asStateFlow()

    /** Vídeo cuyos streams se muestran (película: el propio id). */
    private val _selectedVideo = MutableStateFlow<MetaVideo?>(null)
    val selectedVideo: StateFlow<MetaVideo?> = _selectedVideo.asStateFlow()

    private val _streams = MutableStateFlow<StreamsUi?>(null)
    val streams: StateFlow<StreamsUi?> = _streams.asStateFlow()

    /** Texto de progreso al resolver un torrent con debrid. */
    private val _resolving = MutableStateFlow<String?>(null)
    val resolving: StateFlow<String?> = _resolving.asStateFlow()
    private var resolveJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching { repo.meta(type, id) }
                .onSuccess { m ->
                    _meta.value = m
                    streamId().takeIf { it.startsWith("tt") }?.let { imdb -> launch { _rotten.value = omdb.rottenTomatoes(imdb) } }
                    val seasons = m?.videos?.mapNotNull { it.season }?.distinct()?.sorted().orEmpty()
                    _season.value = seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull()
                    // Películas (o metas sin vídeos): pedir streams ya
                    if (m == null || m.videos.isEmpty() || type == "movie") loadStreams(null)
                }
                .onFailure {
                    _metaError.value = it.toUserMessage()
                    loadStreams(null)
                }
            _loadingMeta.value = false
        }
    }

    fun selectSeason(s: Int) { _season.value = s }

    private var streamsJob: kotlinx.coroutines.Job? = null

    fun loadStreams(video: MetaVideo?) {
        _selectedVideo.value = video
        _streams.value = null
        streamsJob?.cancel()
        streamsJob = viewModelScope.launch {
            // Resultados por partes: cada addon que responde se suma a la lista.
            // Se ordena fuera del hilo principal y, si llegan muchos seguidos, solo el último.
            repo.streamsProgressive(type, streamIdFor(video))
                .conflate()
                .collect { raw ->
                    val ranked = withContext(Dispatchers.Default) { ranker.rank(raw.streams) }
                    _streams.value = StreamsUi(ranked.streams.take(MAX_STREAMS), ranked.hiddenOversized, raw.errors, raw.pending)
                    if (raw.pending > 0) delay(250)
                }
        }
    }

    /** Id para pedir streams: el IMDb de la ficha si lo hay (TMDb da "tmdb:N"). */
    private fun streamId(): String = _meta.value?.id?.takeIf { it.startsWith("tt") } ?: id

    /** IDs IMDb ("tt…") permiten registrar en Trakt. */
    private fun tracking(video: MetaVideo?): TrackedItem? {
        val name = _meta.value?.name ?: return null
        val base = streamId()
        if (!base.startsWith("tt")) return null
        val imdb = base.substringBefore(':')
        return if (video?.season != null && video.episode != null) TrackedItem.Episode(null, imdb, video.season, video.episode, name)
        else if (type == "movie") TrackedItem.Movie(null, imdb, name) else null
    }

    private fun buildRequest(video: MetaVideo?, option: StreamOption, r: ResolvedStream.Playable): PlaybackRequest {
        val m = _meta.value
        val title = buildString {
            append(m?.name ?: option.title)
            if (video?.season != null && video.episode != null) append(" · T${video.season}E${video.episode}")
        }
        return PlaybackRequest(
            key = "addon:$type:${video?.id ?: streamId()}", title = title, url = r.url,
            logo = m?.poster, isLive = type == "channel" || type == "tv",
            userAgent = r.userAgent, referrer = r.referrer, playlistId = -1, group = null,
            subtitle = listOfNotNull(option.sourceName, r.via).joinToString(" · "),
            tracking = tracking(video),
            detailType = type, detailId = id,
        )
    }

    /** Episodio que sigue a [video] (siguiente de la temporada o primero de la próxima). */
    private fun nextVideo(video: MetaVideo?): MetaVideo? {
        val list = _meta.value?.videos?.filter { it.season != null && it.episode != null && (it.season ?: 0) > 0 }
            ?.sortedWith(compareBy({ it.season }, { it.episode })) ?: return null
        val i = list.indexOfFirst { it.id == video?.id }
        if (i < 0) return null
        return list.getOrNull(i + 1)?.takeIf { !AirDates.isFuture(it.released) }
    }

    /** Prepara el "siguiente episodio" del reproductor para [video] (elige solo el mejor enlace). */
    private fun queueNextFor(key: String, video: MetaVideo?) {
        val next = nextVideo(video) ?: return
        val label = "T${next.season}E${next.episode}" + next.title.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        player.queueNext(key, com.iptvdoom.app.player.NextUp(label) {
            val raw = repo.streams(type, streamIdFor(next))
            val ranked = withContext(Dispatchers.Default) { ranker.rank(raw.streams) }.streams.filter { it.option.target !is StreamTarget.External }
            // Se prueban los primeros enlaces hasta que uno se resuelva
            for (cand in ranked.take(4)) {
                val r = runCatching { resolver.resolve(cand.option) { } }.getOrNull()
                if (r is ResolvedStream.Playable) {
                    val req = buildRequest(next, cand.option, r)
                    queueNextFor(req.key, next)
                    _selectedVideo.value = next
                    return@NextUp req
                }
            }
            null
        })
    }

    fun play(option: StreamOption, main: MainViewModel, openExternal: (String) -> Unit) {
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            _resolving.value = "Preparando…"
            runCatching { resolver.resolve(option) { _resolving.value = it } }
                .onSuccess { r ->
                    when (r) {
                        is ResolvedStream.OpenExternally -> openExternal(r.url)
                        is ResolvedStream.Playable -> {
                            val video = _selectedVideo.value
                            val req = buildRequest(video, option, r)
                            if (type != "movie") queueNextFor(req.key, video)
                            main.play(req)
                        }
                    }
                }
                .onFailure { main.message(it.toUserMessage()) }
            _resolving.value = null
        }
    }

    /** Resuelve el enlace y lo devuelve en vez de reproducirlo (para "Enviar a la TV"). */
    fun resolveForCast(option: StreamOption, main: MainViewModel, onReady: (PlaybackRequest) -> Unit) {
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            _resolving.value = "Preparando…"
            runCatching { resolver.resolve(option) { _resolving.value = it } }
                .onSuccess { r ->
                    when (r) {
                        is ResolvedStream.OpenExternally -> main.message("Este enlace se abre fuera de la app: no se puede enviar a la TV")
                        is ResolvedStream.Playable -> onReady(buildRequest(_selectedVideo.value, option, r))
                    }
                }
                .onFailure { main.message(it.toUserMessage()) }
            _resolving.value = null
        }
    }

    // ---------------- Mi lista ----------------
    val myList = profiles.myList
    fun toggleMyList() {
        val m = _meta.value
        profiles.toggleMyList(com.iptvdoom.app.data.profiles.MyListItem(type, id, m?.name ?: id, m?.poster, 0))
    }

    fun cancelResolve() { resolveJob?.cancel(); _resolving.value = null }
}

/** Ficha de un elemento de addon: datos, temporadas/episodios y lista de streams. */
@Composable
fun AddonDetailScreen(main: MainViewModel, onBack: () -> Unit) {
    val vm: AddonDetailViewModel = hiltViewModel()
    val meta by vm.meta.collectAsState()
    val metaError by vm.metaError.collectAsState()
    val loadingMeta by vm.loadingMeta.collectAsState()
    val season by vm.season.collectAsState()
    val selectedVideo by vm.selectedVideo.collectAsState()
    val streams by vm.streams.collectAsState()
    val resolving by vm.resolving.collectAsState()
    val context = LocalContext.current

    if (loadingMeta) { LoadingBox("Cargando ficha…"); return }
    val m = meta
    val episodes = m?.videos?.filter { season == null || it.season == season }.orEmpty()
    val seasons = m?.videos?.mapNotNull { it.season }?.distinct()?.sorted().orEmpty()

    Box(Modifier.fillMaxSize()) {
        (m?.background ?: m?.poster)?.let {
            AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.25f)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background, Color.Transparent))))

        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    AsyncImage(
                        m?.poster, m?.name, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(140.dp).height(210.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(m?.name ?: vm.id, style = MaterialTheme.typography.headlineMedium)
                        val rotten by vm.rotten.collectAsState()
                        val facts = listOfNotNull(m?.releaseInfo, m?.runtime, m?.rating?.let { "★ $it" }, com.iptvdoom.app.data.integrations.omdb.rottenLabel(rotten), m?.genres?.takeIf { it.isNotEmpty() }?.joinToString())
                        if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = MaterialTheme.colorScheme.secondary)
                        val myList by vm.myList.collectAsState()
                        val saved = myList.any { it.type == vm.type && it.id == vm.id }
                        androidx.compose.material3.FilledTonalButton(onClick = vm::toggleMyList, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                            Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null)
                            Text(if (saved) "  En Mi lista" else "  Añadir a Mi lista")
                        }
                        if (m != null && vm.type != "movie") {
                            // Próximo episodio: el de TMDb o el primero con fecha futura del addon
                            val next = m.nextEpisode ?: m.videos.filter { AirDates.isFuture(it.released) }.minByOrNull { it.released.orEmpty() }
                            val last = m.lastEpisode ?: m.videos.filter { it.released != null && !AirDates.isFuture(it.released) }.maxByOrNull { it.released.orEmpty() }
                            if (next != null || m.status != null || last != null) NextEpisodeBanner(
                                m.status, next?.season, next?.episode, next?.title?.takeIf { it.isNotBlank() }, next?.released,
                                last?.season, last?.episode, last?.released,
                            )
                        }
                        m?.description?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis) }
                        m?.let { Text("Ficha: ${it.sourceName}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        metaError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            // Series: temporadas y episodios
            if (episodes.isNotEmpty() && vm.type != "movie") {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(seasons) { s ->
                            FilterChip(
                                selected = s == season, onClick = { vm.selectSeason(s) },
                                label = { Text(if (s == 0) "Especiales" else "Temporada $s") },
                                modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }
                items(episodes) { v ->
                    val sel = v.id == selectedVideo?.id
                    val shape = RoundedCornerShape(10.dp)
                    Row(
                        Modifier.fillMaxWidth().tvFocus(shape, 1.01f).clip(shape)
                            .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface)
                            .clickable { vm.loadStreams(v) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${v.episode ?: "-"}", Modifier.width(36.dp), color = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(v.title.ifBlank { "Episodio ${v.episode}" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            v.overview?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            EpisodeAirDate(v.released)
                        }
                    }
                    if (sel) StreamsBlock(streams, vm, main, context)
                }
            } else {
                item { StreamsBlock(streams, vm, main, context) }
            }
        }
    }

    resolving?.let { msg ->
        val torrentProgress by vm.torrentProgress.collectAsState()
        com.iptvdoom.app.ui.components.PreparingDialog(msg, torrentProgress, vm::cancelResolve)
    }
}

@Composable
private fun StreamsBlock(results: StreamsUi?, vm: AddonDetailViewModel, main: MainViewModel, context: android.content.Context) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Streams", style = MaterialTheme.typography.titleLarge)
        when {
            results == null || (results.streams.isEmpty() && results.pending > 0) -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 8.dp))
                Text(if (results == null) "Consultando addons…" else "Consultando ${results.pending} fuentes…")
            }
            else -> {
                // Errores plegados: con muchos plugins/addons no deben tapar los enlaces
                if (results.errors.isNotEmpty()) {
                    var showErrors by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                    TextButton(onClick = { showErrors = !showErrors }, modifier = Modifier.tvFocus(RoundedCornerShape(12.dp))) {
                        Text(
                            "${results.errors.size} fuentes sin enlaces o con error " + if (showErrors) "▲" else "▼",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (showErrors) results.errors.forEach {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (results.hiddenOversized > 0) Text(
                    "${results.hiddenOversized} enlaces 4K ocultos por superar el tamaño máximo (Ajustes › Streams).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
                if (results.streams.isEmpty() && results.pending == 0) Text("No hay streams disponibles.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (results.pending > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text("${results.streams.size} enlaces · buscando en ${results.pending} fuentes más…",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val isTv = com.iptvdoom.app.ui.components.rememberIsTv()
                var castOption by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<StreamOption?>(null) }
                castOption?.let { opt ->
                    com.iptvdoom.app.ui.components.CastDialog(main.cast, opt.title.lineSequence().firstOrNull().orEmpty(), onPick = { tv ->
                        castOption = null
                        vm.resolveForCast(opt, main) { req -> main.sendToTv(tv, req) }
                    }, onDismiss = { castOption = null })
                }
                // Se dibujan de 20 en 20: cientos de filas a la vez congelaban la TV
                var shown by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(20) }
                results.streams.take(shown).forEach { ranked ->
                    StreamOptionRow(ranked, onCast = if (isTv) null else ({ castOption = ranked.option })) {
                        vm.play(ranked.option, main) { url ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                .onFailure { main.message("No hay ninguna app para abrir este enlace") }
                        }
                    }
                }
                if (results.streams.size > shown) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { shown += 20 },
                        modifier = Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(12.dp)),
                    ) { Text("Ver más enlaces (${results.streams.size - shown})") }
                }
            }
        }
    }
}

/** Fila de un stream con sus etiquetas (reutilizada en las fichas de la lista). */
@Composable
internal fun StreamOptionRow(ranked: RankedStream, onCast: (() -> Unit)? = null, onClick: () -> Unit) {
    val s = ranked.option
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().tvFocus(shape, 1.01f).clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when (s.target) {
                is StreamTarget.Url -> Icons.Default.PlayArrow
                is StreamTarget.Torrent -> Icons.Default.CloudQueue
                is StreamTarget.External -> Icons.Default.OpenInNew
            },
            null, tint = MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            StreamBadges(ranked)
            Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            s.description?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                when (s.target) {
                    is StreamTarget.Url -> "${s.sourceName} · directo"
                    is StreamTarget.Torrent -> "${s.sourceName} · torrent (se ve en la app o con debrid)"
                    is StreamTarget.External -> "${s.sourceName} · se abre fuera de la app"
                },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (onCast != null && s.target !is StreamTarget.External) {
            IconButton(onClick = onCast) { Icon(Icons.Default.Cast, "Enviar a la TV", tint = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** Etiquetas técnicas del stream: idioma, calidad, HDR, origen, plataforma, audio, códec, tamaño…
 *  Se ven como se configuren en Ajustes → Badges de los enlaces. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StreamBadges(ranked: RankedStream) {
    val i = ranked.info
    val cfg = com.iptvdoom.app.ui.components.rememberBadgeSettings().value
    @Composable fun B(text: String, k: com.iptvdoom.app.data.settings.BadgeKind) {
        if (cfg.visible(k)) com.iptvdoom.app.ui.components.StreamBadge(text, k, cfg)
    }
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (i.cached) B("⚡ Listo", com.iptvdoom.app.data.settings.BadgeKind.CACHED)
        if (ranked.preferred) B("★ ${ranked.language?.label ?: ""}", com.iptvdoom.app.data.settings.BadgeKind.LANGUAGE)
        i.resolution?.let { B(it, com.iptvdoom.app.data.settings.BadgeKind.RESOLUTION) }
        i.hdr.forEach { B(it, com.iptvdoom.app.data.settings.BadgeKind.HDR) }
        i.source?.let { B(it, com.iptvdoom.app.data.settings.BadgeKind.SOURCE) }
        i.platform?.let { B(it, com.iptvdoom.app.data.settings.BadgeKind.PLATFORM) }
        i.codec?.let { B(it, com.iptvdoom.app.data.settings.BadgeKind.CODEC) }
        i.sizeGb?.let { B("%.1f GB".format(it), com.iptvdoom.app.data.settings.BadgeKind.SIZE) }
        i.seeders?.let { B("👤 $it", com.iptvdoom.app.data.settings.BadgeKind.SEEDERS) }
    }
    if (!cfg.showAudio) return
    // Línea de audio: idiomas, formato y canales
    val audioParts = buildList {
        if (i.languages.isNotEmpty()) add("🔊 " + i.languages.joinToString(" · "))
        else if (i.multiAudio) add("🔊 Dual / Multi")
        val tech = (i.audio + listOfNotNull(i.channels)).joinToString(" ")
        if (tech.isNotBlank()) add(tech)
    }
    if (audioParts.isNotEmpty()) Text(
        audioParts.joinToString("  ·  "),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 2.dp),
    )
}
