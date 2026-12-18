package com.iptvdoom.app.ui.screens.live

import com.iptvdoom.app.domain.model.AdultFilter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.repository.EpgRepository
import com.iptvdoom.app.data.repository.ParentalRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Group
import com.iptvdoom.app.domain.model.NowNext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Filtro rápido sobre la lista. */
enum class QuickFilter(val label: String) { ALL("Todos"), FAVORITES("Favoritos"), RECENTS("Recientes") }

data class BrowseFilters(
    val group: String? = null,
    val query: String = "",
    val quick: QuickFilter = QuickFilter.ALL,
    val country: String? = null,
    val language: String? = null,
)

/**
 * ViewModel de las pantallas de exploración (directos, películas, series).
 * Combina la lista activa con los filtros y aplica el bloqueo parental.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val channels: ChannelRepository,
    private val epg: EpgRepository,
    private val parental: ParentalRepository,
    settingsRepo: SettingsRepository,
    @ApplicationContext context: Context,
) : ViewModel() {
    /** Última categoría elegida en cada sección (se recuerda al volver a abrir la app). */
    private val prefs = context.getSharedPreferences("browse_state", Context.MODE_PRIVATE)

    private val type = MutableStateFlow(ContentType.LIVE)
    val filters = MutableStateFlow(BrowseFilters())

    private val settings = settingsRepo.settings
    private val playlistId: Flow<Long> = settings.map { it.activePlaylistId }.distinctUntilChanged()

    fun setType(t: ContentType) {
        if (type.value != t || !typeSet) {
            typeSet = true
            type.value = t
            filters.value = BrowseFilters(group = prefs.getString("group_${t.name}", null))
        }
    }
    private var typeSet = false

    val favoriteKeys: StateFlow<Set<String>> =
        channels.favoriteKeys().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /** Grupos con su estado de bloqueo; se ocultan los bloqueados si así se configuró. */
    val groups: StateFlow<List<Group>?> = combine(playlistId, type, settings, parental.unlocked) { pid, t, s, _ -> Triple(pid, t, s) }
        .flatMapLatest { (pid, t, s) ->
            val key = "$pid|$t"
            combine(channels.groups(pid, t), channels.lockedGroups()) { rows, locked ->
                rows.map {
                    val adult = s.blockAdult && AdultFilter.isAdult(it.groupTitle)
                    Group(it.groupTitle, it.count, s.parentalEnabled && (adult || (pid to it.groupTitle) in locked))
                }
                    .filter { !(it.locked && s.hideLockedGroups && !parental.unlockedThisSession) }
            }
                .onEach { groupCache[key] = it }
                // Lo último que se vio sale al instante mientras la base de datos responde
                .onStart { groupCache[key]?.let { emit(it) } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val countries: StateFlow<List<String>> = combine(playlistId, type) { p, t -> p to t }
        .flatMapLatest { (p, t) -> channels.countries(p, t) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val languages: StateFlow<List<String>> = combine(playlistId, type) { p, t -> p to t }
        .flatMapLatest { (p, t) -> channels.languages(p, t) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Elementos visibles según filtros (la búsqueda se retrasa 250 ms al teclear). */
    val items: StateFlow<List<Channel>?> = combine(
        // Solo se espera al teclear la búsqueda; cambiar de categoría es inmediato
        playlistId, type, filters.debounce { if (it.query.isBlank()) 0L else 250L }, groups,
        settings,
    ) { pid, t, f, g, s -> Quad(pid, t, f, g to (s.parentalEnabled && s.blockAdult)) }
        .flatMapLatest { (pid, t, f, gs) ->
            val (g, blockAdult) = gs
            val lockedNames = g.orEmpty().filter { it.locked }.map { it.name }.toSet()
            val base: Flow<List<Channel>> = when (f.quick) {
                QuickFilter.FAVORITES -> channels.favorites(t)
                QuickFilter.RECENTS -> channels.recents(t)
                QuickFilter.ALL -> channels.channelsFast(pid, t, f.group, f.query, f.country, f.language)
            }
            val key = "$pid|$t|$f"
            base.map { list ->
                list.filter { c ->
                    (f.quick == QuickFilter.ALL || f.query.isBlank() || c.name.contains(f.query, true)) &&
                        // Sin grupo elegido, no mezclar canales de categorías bloqueadas
                        (f.group != null || parental.unlockedThisSession || c.group !in lockedNames) &&
                        // Canales de adultos sueltos en otras categorías
                        (!blockAdult || parental.unlockedThisSession || !AdultFilter.isAdult(c.name))
                }.let { list ->
                    // Series M3U con episodios sueltos: una tarjeta por serie
                    if (t == ContentType.SERIES) com.iptvdoom.app.domain.usecase.M3uSeries.group(list) else list
                }
            }.flowOn(kotlinx.coroutines.Dispatchers.Default)
                .onEach { itemCache[key] = it }
                .onStart { itemCache[key]?.let { emit(it) } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val hasActivePlaylist: StateFlow<Boolean?> = playlistId.map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun selectGroup(g: String?) {
        filters.value = filters.value.copy(group = g, quick = QuickFilter.ALL)
        if (typeSet) prefs.edit().putString("group_${type.value.name}", g).apply()
    }

    init {
        // La categoría recordada ya no existe o está bloqueada: volver a "Todas"
        viewModelScope.launch {
            groups.collect { gs ->
                val fg = filters.value.group ?: return@collect
                if (gs == null || gs.isEmpty()) return@collect
                val g = gs.firstOrNull { it.name == fg }
                if (g == null || (g.locked && !parental.unlockedThisSession)) selectGroup(null)
            }
        }
    }
    fun setQuery(q: String) = filters.value.let { filters.value = it.copy(query = q) }
    fun setQuick(q: QuickFilter) = filters.value.let { filters.value = it.copy(quick = q) }
    fun setCountry(c: String?) = filters.value.let { filters.value = it.copy(country = c) }
    fun setLanguage(l: String?) = filters.value.let { filters.value = it.copy(language = l) }

    fun toggleFavorite(c: Channel) { viewModelScope.launch { channels.toggleFavorite(c.key) } }

    fun setGroupLocked(playlistId: Long, group: String, lock: Boolean) {
        viewModelScope.launch { channels.setGroupLocked(playlistId, group, lock) }
    }

    suspend fun nowNext(c: Channel): NowNext = epg.nowNext(c)

    suspend fun activePlaylistId(): Long = settings.first().activePlaylistId
}

/** Últimos resultados en memoria (mientras la app sigue viva no se vuelve a esperar). */
private val groupCache = java.util.concurrent.ConcurrentHashMap<String, List<Group>>()
private val itemCache = object : java.util.LinkedHashMap<String, List<Channel>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Channel>>?) = size > 12
}.let { java.util.Collections.synchronizedMap(it) }

/** Tupla de 4 para combinar flujos. */
data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
