package com.iptvdoom.app.data.integrations.tmdb

import com.iptvdoom.app.domain.integrations.CatalogRef
import com.iptvdoom.app.domain.integrations.ContentSource
import com.iptvdoom.app.domain.integrations.ContentSourceProvider
import com.iptvdoom.app.domain.integrations.MetaDetail
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.domain.integrations.MetaVideo
import com.iptvdoom.app.domain.integrations.StreamOption
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** Aporta los catálogos de TMDb a Explorar cuando hay clave configurada. */
@Singleton
class TmdbCatalogProvider @Inject constructor(private val tmdb: TmdbProvider) : ContentSourceProvider {
    override val priority = 0 // primero: fichas en español y catálogos arriba
    private val source by lazy { TmdbContentSource(tmdb) }
    override suspend fun sources(): List<ContentSource> = if (tmdb.isConfigured()) listOf(source) else emptyList()
}

/**
 * TMDb como fuente de catálogo y fichas (no da streams). Los elementos usan
 * el id "tmdb:N"; al abrir la ficha se traduce al id IMDb ("tt…"), que es el
 * que entienden los addons de streams y Trakt.
 */
class TmdbContentSource(private val tmdb: TmdbProvider) : ContentSource {

    override val sourceId = "tmdb"
    override val name = "TMDb"
    override val logo: String? = null
    private val img = "https://image.tmdb.org/t/p"

    /** (tipo, id de catálogo, nombre, ruta de la API). */
    private val defs = listOf(
        Def("movie", "trending", "Tendencias de la semana", "/trending/movie/week"),
        Def("movie", "popular", "Películas populares", "/movie/popular"),
        Def("movie", "now_playing", "En cines", "/movie/now_playing"),
        Def("movie", "top_rated", "Películas mejor valoradas", "/movie/top_rated"),
        Def("movie", "upcoming", "Próximos estrenos", "/movie/upcoming"),
        Def("series", "trending", "Series en tendencia", "/trending/tv/week"),
        Def("series", "popular", "Series populares", "/tv/popular"),
        Def("series", "on_the_air", "En emisión", "/tv/on_the_air"),
        Def("series", "top_rated", "Series mejor valoradas", "/tv/top_rated"),
    )

    private data class Def(val type: String, val id: String, val name: String, val path: String)

    override fun catalogs(): List<CatalogRef> =
        defs.map { CatalogRef(sourceId, name, it.type, it.id, it.name, searchable = false, requiresExtra = false, genres = emptyList()) } +
            // Catálogos solo de búsqueda (no salen como fila, sí en el buscador)
            listOf("movie", "series").map {
                CatalogRef(sourceId, name, it, "search", "Búsqueda", searchable = true, requiresExtra = true, genres = emptyList())
            }

    private fun tvOrMovie(type: String) = if (type == "series") "tv" else "movie"

    override suspend fun catalog(ref: CatalogRef, search: String?, genre: String?, skip: Int): List<MetaPreview> {
        val page = (skip / 20 + 1).toString()
        val json = if (ref.id == "search") {
            if (search.isNullOrBlank()) return emptyList()
            tmdb.request("/search/${tvOrMovie(ref.type)}", mapOf("query" to search, "language" to "es-ES", "page" to page))
        } else {
            val def = defs.firstOrNull { it.type == ref.type && it.id == ref.id } ?: return emptyList()
            tmdb.request(def.path, mapOf("language" to "es-ES", "region" to "US", "page" to page))
        }
        val arr = json.optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { r ->
            val date = r.optString(if (ref.type == "series") "first_air_date" else "release_date")
            MetaPreview(
                id = "tmdb:${r.optInt("id")}",
                type = ref.type,
                name = r.optString(if (ref.type == "series") "name" else "title"),
                poster = r.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" },
                landscape = false,
                description = r.optString("overview").takeIf { it.isNotBlank() },
                releaseInfo = date.take(4).takeIf { it.isNotBlank() },
                rating = r.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 }?.let { "%.1f".format(it) },
            )
        }
    }

    /** Fichas para ids TMDb y también IMDb (así las fichas salen en español). */
    override fun supportsMeta(type: String, id: String) =
        (type == "movie" || type == "series") && (id.startsWith("tmdb:") || id.startsWith("tt"))

    override suspend fun meta(type: String, id: String): MetaDetail? {
        val kind = tvOrMovie(type)
        val tmdbId: Int = when {
            id.startsWith("tmdb:") -> id.removePrefix("tmdb:").substringBefore(':').toIntOrNull()
            else -> tmdb.request("/find/${id.substringBefore(':')}", mapOf("external_source" to "imdb_id"))
                .optJSONArray(if (kind == "tv") "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id")
        } ?: return null

        val d = tmdb.request("/$kind/$tmdbId", mapOf("language" to "es-ES", "append_to_response" to "external_ids"))
        val imdb = d.optString("imdb_id").takeIf { it.startsWith("tt") }
            ?: d.optJSONObject("external_ids")?.optString("imdb_id")?.takeIf { it.startsWith("tt") }
        // Los addons de streams usan ids IMDb; sin él se conserva el de TMDb
        val baseId = imdb ?: "tmdb:$tmdbId"
        val genres = d.optJSONArray("genres")?.let { g -> (0 until g.length()).mapNotNull { g.optJSONObject(it)?.optString("name") } }.orEmpty()

        val videos = if (kind == "tv") episodes(tmdbId, d, baseId) else emptyList()
        val runtime = if (kind == "movie") d.optInt("runtime", 0) else d.optJSONArray("episode_run_time")?.optInt(0, 0) ?: 0
        val year = d.optString(if (kind == "tv") "first_air_date" else "release_date").take(4)

        return MetaDetail(
            id = baseId,
            type = type,
            name = d.optString(if (kind == "tv") "name" else "title"),
            poster = d.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w500$it" },
            background = d.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$img/w1280$it" },
            logo = null,
            description = d.optString("overview").takeIf { it.isNotBlank() },
            releaseInfo = year.takeIf { it.isNotBlank() },
            rating = d.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 }?.let { "%.1f".format(it) },
            genres = genres,
            runtime = runtime.takeIf { it > 0 }?.let { "$it min" },
            videos = videos,
            sourceName = name,
        )
    }

    /** Episodios de todas las temporadas (en paralelo), con ids "tt…:T:E". */
    private suspend fun episodes(tmdbId: Int, show: JSONObject, baseId: String): List<MetaVideo> = coroutineScope {
        val seasons = show.optJSONArray("seasons") ?: return@coroutineScope emptyList()
        (0 until seasons.length()).mapNotNull { seasons.optJSONObject(it)?.optInt("season_number", -1) }
            .filter { it >= 0 }.take(40)
            .map { n ->
                async {
                    runCatching {
                        val s = tmdb.request("/tv/$tmdbId/season/$n", mapOf("language" to "es-ES"))
                        val eps = s.optJSONArray("episodes")
                        if (eps == null) emptyList() else (0 until eps.length()).mapNotNull { eps.optJSONObject(it) }.map { e ->
                            val ep = e.optInt("episode_number")
                            MetaVideo(
                                id = "$baseId:$n:$ep",
                                title = e.optString("name"),
                                season = n,
                                episode = ep,
                                released = e.optString("air_date").takeIf { it.isNotBlank() },
                                thumbnail = e.optString("still_path").takeIf { it.startsWith("/") }?.let { "$img/w300$it" },
                                overview = e.optString("overview").takeIf { it.isNotBlank() },
                            )
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
    }

    override fun supportsStreams(type: String, id: String) = false
    override suspend fun streams(type: String, id: String): List<StreamOption> = emptyList()
}
