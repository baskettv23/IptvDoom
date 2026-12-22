package com.iptvdoom.app.data.integrations.tmdb

import com.iptvdoom.app.domain.integrations.CatalogFilter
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

    // Géneros oficiales de TMDb (ids estables de la API)
    private val movieGenres = listOf(
        "28" to "Acción", "12" to "Aventura", "16" to "Animación", "35" to "Comedia", "80" to "Crimen",
        "99" to "Documental", "18" to "Drama", "10751" to "Familia", "14" to "Fantasía", "36" to "Historia",
        "27" to "Terror", "10402" to "Música", "9648" to "Misterio", "10749" to "Romance",
        "878" to "Ciencia ficción", "10770" to "Película de TV", "53" to "Suspense", "10752" to "Bélica", "37" to "Western",
    )
    private val tvGenres = listOf(
        "10759" to "Acción y aventura", "16" to "Animación", "35" to "Comedia", "80" to "Crimen",
        "99" to "Documental", "18" to "Drama", "10751" to "Familia", "10762" to "Infantil", "9648" to "Misterio",
        "10763" to "Noticias", "10764" to "Reality", "10765" to "Ciencia ficción y fantasía", "10766" to "Telenovela",
        "10767" to "Entrevistas", "10768" to "Guerra y política", "37" to "Western",
    )
    private val movieSorts = listOf(
        "popularity.desc" to "Más populares", "vote_average.desc" to "Mejor valoradas",
        "primary_release_date.desc" to "Más recientes", "revenue.desc" to "Más taquilleras",
        "original_title.asc" to "Título A-Z",
    )
    private val tvSorts = listOf(
        "popularity.desc" to "Más populares", "vote_average.desc" to "Mejor valoradas",
        "first_air_date.desc" to "Más recientes", "original_name.asc" to "Título A-Z",
    )
    private val years: List<Pair<String, String>> =
        (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1 downTo 1900).map { it.toString() to it.toString() }

    private fun filtersFor(type: String, withGenre: Boolean): List<CatalogFilter> = buildList {
        if (withGenre) add(CatalogFilter("genre", "Género", if (type == "series") tvGenres else movieGenres))
        add(CatalogFilter("year", "Año", years))
        add(CatalogFilter("sort", "Orden", if (type == "series") tvSorts else movieSorts))
    }

    override fun catalogs(): List<CatalogRef> = buildList {
        // Todo el catálogo, con filtros (se recorre con "Ver todo")
        add(CatalogRef(sourceId, name, "movie", "all", "Todas las películas", false, false, filtersFor("movie", true)))
        add(CatalogRef(sourceId, name, "series", "all", "Todas las series", false, false, filtersFor("series", true)))
        defs.forEach { add(CatalogRef(sourceId, name, it.type, it.id, it.name, searchable = false, requiresExtra = false)) }
        // Una fila por género
        movieGenres.forEach { (gid, label) ->
            add(CatalogRef(sourceId, name, "movie", "genre_$gid", "Películas · $label", false, false, filtersFor("movie", false)))
        }
        tvGenres.forEach { (gid, label) ->
            add(CatalogRef(sourceId, name, "series", "genre_$gid", "Series · $label", false, false, filtersFor("series", false)))
        }
        // Solo búsqueda (no sale como fila)
        listOf("movie", "series").forEach {
            add(CatalogRef(sourceId, name, it, "search", "Búsqueda", searchable = true, requiresExtra = true))
        }
    }

    private fun tvOrMovie(type: String) = if (type == "series") "tv" else "movie"

    override suspend fun catalog(ref: CatalogRef, search: String?, filters: Map<String, String>, skip: Int): List<MetaPreview> {
        val pageNum = skip / 20 + 1
        if (pageNum > 500) return emptyList() // TMDb no sirve más allá de la página 500
        val page = pageNum.toString()
        val tv = ref.type == "series"
        val json = when {
            ref.id == "search" -> {
                if (search.isNullOrBlank()) return emptyList()
                tmdb.request("/search/${tvOrMovie(ref.type)}", mapOf("query" to search, "language" to "es-ES", "page" to page))
            }
            ref.id == "all" || ref.id.startsWith("genre_") -> {
                // /discover: recorre todo el catálogo con filtros
                val genre = ref.id.removePrefix("genre_").takeIf { ref.id.startsWith("genre_") } ?: filters["genre"]
                val sort = filters["sort"] ?: "popularity.desc"
                tmdb.request(
                    "/discover/${tvOrMovie(ref.type)}",
                    mapOf(
                        "language" to "es-ES", "page" to page, "sort_by" to sort, "include_adult" to "false",
                        "with_genres" to genre,
                        (if (tv) "first_air_date_year" else "primary_release_year") to filters["year"],
                        // Con orden por nota, exigir votos para evitar títulos con 1 voto
                        "vote_count.gte" to if (sort.startsWith("vote_average")) "200" else null,
                    ),
                )
            }
            else -> {
                val def = defs.firstOrNull { it.type == ref.type && it.id == ref.id } ?: return emptyList()
                tmdb.request(def.path, mapOf("language" to "es-ES", "page" to page))
            }
        }
        if (pageNum > json.optInt("total_pages", 1)) return emptyList()
        val arr = json.optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { r ->
            val date = r.optString(if (tv) "first_air_date" else "release_date")
            MetaPreview(
                id = "tmdb:${r.optInt("id")}",
                type = ref.type,
                name = r.optString(if (tv) "name" else "title"),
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
        // Los addons de streams usan ids IMDb; si TMDb no lo tiene se busca en TVmaze y Cinemeta
        val baseId = imdb ?: imdbFallback(kind, d) ?: "tmdb:$tmdbId"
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
            status = d.optString("status").takeIf { kind == "tv" && it.isNotBlank() },
            nextEpisode = scheduled(d.optJSONObject("next_episode_to_air"), baseId),
            lastEpisode = scheduled(d.optJSONObject("last_episode_to_air"), baseId),
        )
    }

    /** IMDb cuando TMDb no lo trae (series y películas nuevas): TVmaze por TVDB y luego Cinemeta por nombre + año. */
    private suspend fun imdbFallback(kind: String, d: JSONObject): String? {
        val ext = d.optJSONObject("external_ids")
        val year = (d.optString("first_air_date").ifBlank { d.optString("release_date") }).take(4)
        if (kind == "tv") {
            val tvdb = ext?.optInt("tvdb_id", 0)?.takeIf { it > 0 }
            if (tvdb != null) tmdb.publicJson("https://api.tvmaze.com/lookup/shows?thetvdb=$tvdb")
                ?.let { runCatching { JSONObject(it).optJSONObject("externals")?.optString("imdb") }.getOrNull() }
                ?.takeIf { it.startsWith("tt") }?.let { return it }
        }
        val names = listOf(d.optString("original_name"), d.optString("original_title"), d.optString("name"), d.optString("title"))
            .filter { it.isNotBlank() }.distinct()
        val ctype = if (kind == "tv") "series" else "movie"
        fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]"), "")
        for (n in names) {
            if (kind == "tv") {
                tmdb.publicJson("https://api.tvmaze.com/singlesearch/shows?q=" + java.net.URLEncoder.encode(n, "UTF-8"))
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                    ?.takeIf { norm(it.optString("name")) == norm(n) && (year.isBlank() || it.optString("premiered").startsWith(year)) }
                    ?.optJSONObject("externals")?.optString("imdb")?.takeIf { it.startsWith("tt") }?.let { return it }
            }
            val body = tmdb.publicJson("https://v3-cinemeta.strem.io/catalog/$ctype/top/search=" +
                java.net.URLEncoder.encode(n, "UTF-8").replace("+", "%20") + ".json") ?: continue
            val metas = runCatching { JSONObject(body).optJSONArray("metas") }.getOrNull() ?: continue
            for (i in 0 until metas.length()) {
                val m = metas.optJSONObject(i) ?: continue
                val y = m.optString("releaseInfo").ifBlank { m.optString("year") }.take(4)
                val idm = m.optString("imdb_id").ifBlank { m.optString("id") }
                if (idm.startsWith("tt") && norm(m.optString("name")) == norm(n) && (year.isBlank() || y == year)) return idm
            }
        }
        return null
    }

    private fun scheduled(o: JSONObject?, baseId: String): MetaVideo? {
        o ?: return null
        val s = o.optInt("season_number", -1); val e = o.optInt("episode_number", -1)
        if (s < 0 || e < 0) return null
        return MetaVideo("$baseId:$s:$e", o.optString("name"), s, e, o.optString("air_date").takeIf { it.isNotBlank() }, null, null)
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
