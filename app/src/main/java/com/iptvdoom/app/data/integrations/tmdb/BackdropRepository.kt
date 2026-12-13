package com.iptvdoom.app.data.integrations.tmdb

import com.iptvdoom.app.data.repository.ChannelRepository
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.ContentType
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Imágenes para el fondo animado de la app: fondos de películas y series en
 * tendencia de TMDb. Sin clave de TMDb usa las carátulas de las películas de
 * la lista activa. Se recalcula como mucho cada 6 horas.
 */
@Singleton
class BackdropRepository @Inject constructor(
    private val tmdb: TmdbProvider,
    private val channels: ChannelRepository,
    private val settings: SettingsRepository,
) {
    private val img = "https://image.tmdb.org/t/p/w1280"
    @Volatile private var cached: Pair<Long, List<String>>? = null

    suspend fun urls(): List<String> {
        cached?.let { (t, l) -> if (System.currentTimeMillis() - t < 6 * 3600_000L && l.isNotEmpty()) return l }
        val list = runCatching { fromTmdb() }.getOrDefault(emptyList()).ifEmpty { fromPlaylist() }
        if (list.isNotEmpty()) cached = System.currentTimeMillis() to list
        return list
    }

    private suspend fun fromTmdb(): List<String> {
        if (!tmdb.isConfigured()) return emptyList()
        val paths = LinkedHashSet<String>()
        for (path in listOf("/trending/movie/week", "/trending/tv/week", "/movie/popular", "/movie/top_rated")) {
            for (page in 1..2) {
                val res = runCatching { tmdb.request(path, mapOf("page" to "$page", "language" to "es-ES")) }.getOrNull() ?: continue
                val arr = res.optJSONArray("results") ?: continue
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.optString("backdrop_path")?.takeIf { it.startsWith("/") }?.let { paths += it }
                }
            }
        }
        return paths.map { img + it }.shuffled()
    }

    private suspend fun fromPlaylist(): List<String> {
        val pid = settings.current().activePlaylistId
        if (pid <= 0) return emptyList()
        return runCatching { channels.channels(pid, ContentType.MOVIE, null, "", null, null).first() }
            .getOrDefault(emptyList())
            .mapNotNull { c -> c.logo?.takeIf { it.startsWith("http") } }
            .distinct().shuffled().take(60)
    }
}
