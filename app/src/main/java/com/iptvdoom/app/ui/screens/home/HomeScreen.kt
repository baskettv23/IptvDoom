package com.iptvdoom.app.ui.screens.home

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.data.integrations.trakt.TraktService
import com.iptvdoom.app.data.profiles.ContinueItem
import com.iptvdoom.app.data.profiles.MyListItem
import com.iptvdoom.app.data.profiles.Profile
import com.iptvdoom.app.data.profiles.ProfileRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.ui.MainViewModel
import com.iptvdoom.app.ui.components.EmptyState
import com.iptvdoom.app.ui.components.rememberIsTv
import com.iptvdoom.app.ui.components.tvFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.inject.Inject

/** Título destacado de la portada. */
data class HeroItem(
    val type: String, val id: String, val title: String, val overview: String?,
    val backdrop: String?, val year: String?, val rating: String?, val trailerKey: String?,
)

data class HomeRow(val title: String, val items: List<MetaPreview>)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val tmdb: TmdbProvider,
    private val trakt: TraktService,
    val profiles: ProfileRepository,
    settingsRepo: SettingsRepository,
) : ViewModel() {
    private val lang = "es-MX"
    private val img = "https://image.tmdb.org/t/p"

    val settings = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _heroes = MutableStateFlow<List<HeroItem>>(emptyList())
    val heroes: StateFlow<List<HeroItem>> = _heroes.asStateFlow()
    private val _rows = MutableStateFlow<List<HomeRow>?>(null)
    val rows: StateFlow<List<HomeRow>?> = _rows.asStateFlow()
    private val _traktRow = MutableStateFlow<List<Pair<MetaPreview, Float>>>(emptyList())
    val traktRow: StateFlow<List<Pair<MetaPreview, Float>>> = _traktRow.asStateFlow()
    private val _noTmdb = MutableStateFlow(false)
    val noTmdb: StateFlow<Boolean> = _noTmdb.asStateFlow()

    init {
        // Recarga al cambiar de perfil (infantil o no)
        viewModelScope.launch {
            profiles.active.map { it?.kids to it?.id }.distinctUntilChanged().collect { load() }
        }
    }

    fun load() {
        viewModelScope.launch {
            if (!tmdb.isConfigured()) { _noTmdb.value = true; _rows.value = emptyList(); return@launch }
            _noTmdb.value = false
            val kids = profiles.active.value?.kids == true
            val base = mapOf("language" to lang, "region" to "MX", "include_adult" to "false")
            val kidsMovie = base + mapOf("with_genres" to "16|10751", "sort_by" to "popularity.desc", "certification_country" to "US", "certification.lte" to "PG")
            val kidsTv = base + mapOf("with_genres" to "16|10762", "sort_by" to "popularity.desc")
            val defs: List<Triple<String, String, Map<String, String?>>> = if (kids) listOf(
                Triple("Películas para la familia", "/discover/movie", kidsMovie),
                Triple("Series infantiles", "/discover/tv", kidsTv),
                Triple("Animación mejor valorada", "/discover/movie", kidsMovie + mapOf("sort_by" to "vote_average.desc", "vote_count.gte" to "500")),
            ) else listOf(
                Triple("Tendencias de la semana", "/trending/all/week", base),
                Triple("Estrenos en cines", "/movie/now_playing", base),
                Triple("Series populares", "/tv/popular", base),
                Triple("Películas populares", "/movie/popular", base),
                Triple("Mejor valoradas", "/movie/top_rated", base),
                Triple("Series más valoradas", "/tv/top_rated", base),
            )
            val rows = coroutineScope {
                defs.map { (title, path, params) ->
                    async { runCatching { HomeRow(title, parse(tmdb.request(path, params), path.contains("/tv"))) }.getOrNull() }
                }.awaitAll().filterNotNull().filter { it.items.isNotEmpty() }
            }
            // "Para ti": recomendaciones del último título con ficha de TMDb
            val seed = (profiles.continueWatching.value.mapNotNull { it.request.detailId?.let { id -> (it.request.detailType ?: "movie") to id } } +
                profiles.myList.value.map { it.type to it.id }).firstOrNull { it.second.startsWith("tmdb:") }
            val forYou = seed?.let { (type, id) ->
                val n = id.removePrefix("tmdb:")
                val kind = if (type == "movie") "movie" else "tv"
                runCatching { HomeRow("Para ti", parse(tmdb.request("/$kind/$n/recommendations", base), kind == "tv")) }.getOrNull()
            }?.takeIf { it.items.isNotEmpty() }
            _rows.value = listOfNotNull(forYou) + rows
            // Portada: los 6 primeros de la primera fila con fondo
            val first = (rows.firstOrNull()?.items ?: emptyList()).take(6)
            _heroes.value = coroutineScope { first.map { m -> async { hero(m) } }.awaitAll().filterNotNull() }
            runCatching { trakt.playbackProgress() }.getOrNull()?.let { list ->
                _traktRow.value = coroutineScope {
                    list.take(12).map { p ->
                        async {
                            val kind = if (p.type == "movie") "movie" else "tv"
                            runCatching { tmdb.request("/$kind/${p.tmdbId}", mapOf("language" to lang)) }.getOrNull()
                                ?.let { toMeta(it, kind == "tv") }?.let { it.copy(name = p.label) to p.percent / 100f }
                        }
                    }.awaitAll().filterNotNull()
                }
            }
        }
    }

    private suspend fun hero(m: MetaPreview): HeroItem? {
        val n = m.id.removePrefix("tmdb:")
        val kind = if (m.type == "movie") "movie" else "tv"
        val d = runCatching { tmdb.request("/$kind/$n", mapOf("language" to lang, "append_to_response" to "videos", "include_video_language" to "es,en,null")) }.getOrNull() ?: return null
        val backdrop = d.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$img/w1280$it" } ?: return null
        val vids = d.optJSONObject("videos")?.optJSONArray("results")
        val trailer = vids?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .filter { it.optString("site") == "YouTube" && it.optString("type") in setOf("Trailer", "Teaser") }
                .sortedBy { (if (it.optString("iso_639_1") == "es") 0 else 1) * 10 + (if (it.optString("type") == "Trailer") 0 else 1) }
                .firstOrNull()?.optString("key")
        }
        return HeroItem(m.type, m.id, m.name, d.optString("overview").takeIf { it.isNotBlank() } ?: m.description,
            backdrop, m.releaseInfo, m.rating, trailer)
    }

    private fun parse(j: JSONObject, tv: Boolean): List<MetaPreview> {
        val a = j.optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .filter { it.optString("media_type") != "person" }
            .mapNotNull { toMeta(it, tv) }
    }

    private fun toMeta(r: JSONObject, tvDefault: Boolean): MetaPreview? {
        val id = r.optInt("id").takeIf { it > 0 } ?: return null
        val tv = when (r.optString("media_type")) { "tv" -> true; "movie" -> false; else -> tvDefault }
        val poster = r.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" } ?: return null
        return MetaPreview(
            id = "tmdb:$id", type = if (tv) "series" else "movie",
            name = r.optString(if (tv) "name" else "title"),
            poster = poster, landscape = false,
            description = r.optString("overview").takeIf { it.isNotBlank() },
            releaseInfo = r.optString(if (tv) "first_air_date" else "release_date").take(4).takeIf { it.length == 4 },
            rating = r.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 }?.let { String.format("%.1f", it) },
        )
    }

    fun toggleMyList(h: HeroItem) = profiles.toggleMyList(MyListItem(h.type, h.id, h.title, null, 0))
}

/**
 * Inicio estilo plataforma: portada con tráiler (sin sonido), y filas de
 * Continuar viendo, Mi lista, Para ti, tendencias y estrenos.
 */
@Composable
fun HomeScreen(
    main: MainViewModel,
    onOpen: (type: String, id: String) -> Unit,
    onRoulette: () -> Unit,
    onProfiles: () -> Unit,
    onServices: () -> Unit,
) {
    val vm: HomeViewModel = hiltViewModel()
    val heroes by vm.heroes.collectAsState()
    val rows by vm.rows.collectAsState()
    val noTmdb by vm.noTmdb.collectAsState()
    val cont by vm.profiles.continueWatching.collectAsState()
    val myList by vm.profiles.myList.collectAsState()
    val profile by vm.profiles.active.collectAsState()
    val traktRow by vm.traktRow.collectAsState()
    val settings by vm.settings.collectAsState()
    val isTv = rememberIsTv()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Hero(
                heroes, profile, isTv, trailers = settings?.homeTrailers != false,
                inList = { h -> myList.any { it.type == h.type && it.id == h.id } },
                onOpen = { onOpen(it.type, it.id) }, onToggleList = vm::toggleMyList,
                onRoulette = onRoulette, onProfiles = onProfiles,
            )
        }
        if (noTmdb) item {
            EmptyState("Falta la clave de TMDb", "Las portadas, tendencias y recomendaciones vienen de TMDb. Añade tu clave en Servicios.") {
                Button(onClick = onServices, modifier = Modifier.tvFocus()) { Text("Ir a Servicios") }
            }
        }
        if (cont.isNotEmpty()) item {
            RowTitle("Continuar viendo")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(cont, key = { it.key }) { c ->
                    ContinueCard(c, onClick = {
                        val r = c.request
                        // Los torrents de la app no se pueden reanudar por URL: se abre la ficha
                        if (r.url.startsWith("http://127.0.0.1:") && r.detailType != null && r.detailId != null) onOpen(r.detailType, r.detailId)
                        else main.resume(c)
                    }, onRemove = { vm.profiles.removeContinue(c.key) })
                }
            }
        }
        if (traktRow.isNotEmpty()) item {
            RowTitle("Continuar en Trakt")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(traktRow, key = { it.first.type + it.first.id }) { (m, pct) -> PosterCard(m, pct) { onOpen(m.type, m.id) } }
            }
        }
        if (myList.isNotEmpty()) item {
            RowTitle("Mi lista")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(myList, key = { it.type + it.id }) { m ->
                    PosterCard(MetaPreview(m.id, m.type, m.name, m.poster, false, null, null, null), null) { onOpen(m.type, m.id) }
                }
            }
        }
        rows?.forEach { row ->
            item(key = row.title) {
                RowTitle(row.title)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(row.items, key = { it.type + it.id }) { m -> PosterCard(m, null) { onOpen(m.type, m.id) } }
                }
            }
        }
        if (rows == null) item {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun RowTitle(t: String) {
    Text(t, Modifier.padding(start = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}

@Composable
private fun Hero(
    heroes: List<HeroItem>, profile: Profile?, isTv: Boolean, trailers: Boolean,
    inList: (HeroItem) -> Boolean, onOpen: (HeroItem) -> Unit, onToggleList: (HeroItem) -> Unit,
    onRoulette: () -> Unit, onProfiles: () -> Unit,
) {
    var index by remember { mutableIntStateOf(0) }
    var showTrailer by remember { mutableStateOf(false) }
    val h = heroes.getOrNull(index % maxOf(1, heroes.size))
    // Cambia de destacado cada 30 s (o 12 s sin tráiler); el tráiler entra a los 3 s
    LaunchedEffect(heroes, index) {
        showTrailer = false
        if (heroes.isEmpty()) return@LaunchedEffect
        delay(3000)
        showTrailer = trailers && h?.trailerKey != null
        delay(if (showTrailer) 30_000 else 9_000)
        index++
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = if (isTv) (maxWidth * 0.36f) else (maxWidth * 0.62f)
        Box(Modifier.fillMaxWidth().height(height)) {
            Crossfade(h?.backdrop, label = "hero") { url ->
                if (url != null) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
            }
            AnimatedVisibility(showTrailer && h?.trailerKey != null, enter = fadeIn(), exit = fadeOut()) {
                h?.trailerKey?.let { TrailerView(it) }
            }
            // Degradados para leer el texto
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, MaterialTheme.colorScheme.background))))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.85f), Color.Transparent))))

            // Perfil arriba a la derecha
            profile?.let { p ->
                Box(
                    Modifier.align(Alignment.TopEnd).padding(14.dp).size(44.dp).tvFocus(CircleShape, 1.1f).clip(CircleShape)
                        .background(Color(p.color)).clickable(onClick = onProfiles),
                    contentAlignment = Alignment.Center,
                ) { Text(p.avatar, style = MaterialTheme.typography.titleLarge) }
            }

            if (h != null) Column(
                Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 12.dp, end = 20.dp).fillMaxWidth(if (isTv) 0.5f else 1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(h.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(h.year, h.rating?.let { "★ $it" }, if (h.type == "movie") "Película" else "Serie")
                Text(facts.joinToString("  ·  "), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                if (isTv) h.overview?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.85f)) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { onOpen(h) }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(Icons.Default.PlayArrow, null); Text(" Ver")
                    }
                    val saved = inList(h)
                    FilledTonalButton(onClick = { onToggleList(h) }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null); Text(if (saved) " En Mi lista" else " Mi lista")
                    }
                    FilledTonalButton(onClick = onRoulette, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(Icons.Default.Casino, null); Text(" ¿Qué veo hoy?")
                    }
                }
            }
        }
    }
}

/** Tráiler de YouTube sin sonido, sin controles y sin quitar el foco del mando. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TrailerView(key: String) {
    var view by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(key) { onDispose { view?.let { runCatching { it.loadUrl("about:blank"); it.destroy() } } } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                isFocusable = false
                isFocusableInTouchMode = false
                setOnTouchListener { _, _ -> true }
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.domStorageEnabled = true
                webChromeClient = WebChromeClient()
                val origin = "https://iptvdoom.app"
                val html = """
                    <html><body style="margin:0;background:#000;overflow:hidden">
                    <iframe style="position:absolute;top:-12%;left:-12%;width:124%;height:124%;border:0"
                      src="https://www.youtube-nocookie.com/embed/$key?autoplay=1&mute=1&controls=0&loop=1&playlist=$key&modestbranding=1&rel=0&iv_load_policy=3&playsinline=1&disablekb=1&origin=$origin"
                      allow="autoplay; encrypted-media" referrerpolicy="strict-origin-when-cross-origin"></iframe>
                    </body></html>
                """.trimIndent()
                loadDataWithBaseURL("$origin/", html, "text/html", "utf-8", null)
                view = this
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(c: ContinueItem, onClick: () -> Unit, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(230.dp).tvFocus(shape, 1.05f).clip(shape).background(MaterialTheme.colorScheme.surface)
        .combinedClickable(onClick = onClick, onLongClick = onRemove)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            c.image?.let { AsyncImage(it, c.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))
            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(42.dp))
            val left = ((c.durationMs - c.positionMs) / 60_000L).coerceAtLeast(1)
            Text("Quedan $left min", color = Color.White, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
        LinearProgressIndicator(progress = { c.percent }, modifier = Modifier.fillMaxWidth().height(4.dp))
        Text(c.title, Modifier.padding(8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PosterCard(m: MetaPreview, progress: Float?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.width(124.dp).tvFocus(shape, 1.07f).clip(shape).background(MaterialTheme.colorScheme.surface)
        .combinedClickableCompat(onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            if (m.poster != null) AsyncImage(m.poster, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(m.name, Modifier.align(Alignment.Center).padding(6.dp), fontWeight = FontWeight.Bold, maxLines = 3)
            m.rating?.let {
                Text("★ $it", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 5.dp, vertical = 2.dp))
            }
        }
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().height(3.dp)) }
        Text(m.name, Modifier.padding(horizontal = 6.dp, vertical = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)
