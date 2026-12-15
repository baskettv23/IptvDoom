package com.iptvdoom.app.ui.screens.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.data.profiles.ProfileRepository
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.ui.components.tvFocus
import com.iptvdoom.app.util.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.random.Random

/** Géneros de TMDb (películas / series) para la ruleta. */
private data class Genre(val name: String, val movie: Int?, val tv: Int?)
private val GENRES = listOf(
    Genre("Acción", 28, 10759), Genre("Comedia", 35, 35), Genre("Terror", 27, null), Genre("Drama", 18, 18),
    Genre("Ciencia ficción", 878, 10765), Genre("Animación", 16, 16), Genre("Suspenso", 53, null),
    Genre("Crimen", 80, 80), Genre("Romance", 10749, null), Genre("Familia", 10751, 10751),
    Genre("Aventura", 12, 10759), Genre("Misterio", 9648, 9648), Genre("Fantasía", 14, 10765), Genre("Documental", 99, 99),
)
private val RATINGS = listOf(0.0 to "Cualquier nota", 6.0 to "★ 6+", 7.0 to "★ 7+", 8.0 to "★ 8+")

data class RouletteState(
    val type: String = "movie",
    val genre: String? = null,
    val minRating: Double = 6.5,
    val spinning: Boolean = false,
    val reel: List<MetaPreview> = emptyList(),
    val pick: MetaPreview? = null,
    val error: String? = null,
)

@HiltViewModel
class RouletteViewModel @Inject constructor(
    private val tmdb: TmdbProvider,
    private val profiles: ProfileRepository,
) : ViewModel() {
    private val _s = MutableStateFlow(RouletteState())
    val state: StateFlow<RouletteState> = _s.asStateFlow()
    private val img = "https://image.tmdb.org/t/p"

    fun setType(t: String) { _s.value = _s.value.copy(type = t) }
    fun setGenre(g: String?) { _s.value = _s.value.copy(genre = g) }
    fun setRating(r: Double) { _s.value = _s.value.copy(minRating = r) }

    fun spin() {
        val st = _s.value
        if (st.spinning) return
        _s.value = st.copy(spinning = true, pick = null, error = null)
        viewModelScope.launch {
            runCatching {
                val tv = st.type == "series"
                val g = GENRES.firstOrNull { it.name == st.genre }
                val genreId = if (tv) g?.tv else g?.movie
                val kids = profiles.active.value?.kids == true
                val params = mutableMapOf<String, String?>(
                    "language" to "es-MX", "include_adult" to "false", "sort_by" to "popularity.desc",
                    "vote_count.gte" to "150", "vote_average.gte" to st.minRating.takeIf { it > 0 }?.toString(),
                    "with_genres" to (genreId?.toString() ?: if (kids) (if (tv) "16|10762" else "16|10751") else null),
                )
                val path = if (tv) "/discover/tv" else "/discover/movie"
                val first = tmdb.request(path, params + ("page" to "1"))
                val pages = first.optInt("total_pages", 1).coerceIn(1, 25)
                val page = tmdb.request(path, params + ("page" to Random.nextInt(1, pages + 1).toString()))
                val a = page.optJSONArray("results") ?: error("Sin resultados")
                val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { r ->
                    val id = r.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                    val poster = r.optString("poster_path").takeIf { it.startsWith("/") } ?: return@mapNotNull null
                    MetaPreview("tmdb:$id", st.type, r.optString(if (tv) "name" else "title"), "$img/w342$poster", false,
                        r.optString("overview").takeIf { it.isNotBlank() },
                        r.optString(if (tv) "first_air_date" else "release_date").take(4).takeIf { it.length == 4 },
                        r.optDouble("vote_average").takeIf { it > 0 }?.let { String.format("%.1f", it) })
                }.shuffled()
                if (list.isEmpty()) error("No encontré nada con esos filtros. Prueba otro género o nota.")
                // Animación: los pósters pasan rápido y frenan hasta el elegido
                for (i in 0 until 18) {
                    _s.value = _s.value.copy(reel = listOf(list[i % list.size]))
                    delay(60L + i * i * 3L)
                }
                _s.value = _s.value.copy(pick = list.first(), reel = listOf(list.first()))
            }.onFailure { _s.value = _s.value.copy(error = it.toUserMessage()) }
            _s.value = _s.value.copy(spinning = false)
        }
    }
}

/** "¿Qué veo hoy?": eliges tipo, género y nota, y la ruleta escoge por ti. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouletteScreen(onBack: () -> Unit, onOpen: (type: String, id: String) -> Unit) {
    val vm: RouletteViewModel = hiltViewModel()
    val s by vm.state.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
            Text("🎲 ¿Qué veo hoy?", style = MaterialTheme.typography.headlineMedium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("movie" to "Película", "series" to "Serie").forEach { (t, l) ->
                FilterChip(selected = s.type == t, onClick = { vm.setType(t) }, label = { Text(l) }, modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)))
            }
            Text("   ")
            RATINGS.forEach { (r, l) ->
                FilterChip(selected = s.minRating == r || (r == 6.0 && s.minRating == 6.5), onClick = { vm.setRating(r) }, label = { Text(l) },
                    modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = s.genre == null, onClick = { vm.setGenre(null) }, label = { Text("Cualquiera") }, modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)))
            GENRES.filter { if (s.type == "series") it.tv != null else it.movie != null }.forEach { g ->
                FilterChip(selected = s.genre == g.name, onClick = { vm.setGenre(g.name) }, label = { Text(g.name) }, modifier = Modifier.tvFocus(RoundedCornerShape(8.dp)))
            }
        }

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val m = s.reel.firstOrNull()
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shake = remember { Animatable(0f) }
                Box(
                    Modifier.width(190.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .graphicsLayer { rotationZ = if (s.spinning) shake.value else 0f },
                    contentAlignment = Alignment.Center,
                ) {
                    if (m != null) AsyncImage(m.poster, m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text("🎬", style = MaterialTheme.typography.displayLarge)
                }
                s.pick?.let { p ->
                    Text(p.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(listOfNotNull(p.releaseInfo, p.rating?.let { "★ $it" }).joinToString("  ·  "), color = MaterialTheme.colorScheme.primary)
                    p.description?.let { Text(it, maxLines = 4, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.width(420.dp)) }
                }
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = vm::spin, enabled = !s.spinning, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                        Icon(Icons.Default.Casino, null); Text(if (s.pick == null) "  Girar la ruleta" else "  Otra vez")
                    }
                    s.pick?.let { p ->
                        OutlinedButton(onClick = { onOpen(p.type, p.id) }, modifier = Modifier.tvFocus(RoundedCornerShape(50))) {
                            Icon(Icons.Default.PlayArrow, null); Text("  Ver")
                        }
                    }
                }
                Box(Modifier.height(20.dp))
            }
        }
    }
}
