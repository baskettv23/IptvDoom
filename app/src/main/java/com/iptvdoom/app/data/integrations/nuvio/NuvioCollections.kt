package com.iptvdoom.app.data.integrations.nuvio

import android.content.Context
import android.net.Uri
import com.iptvdoom.app.data.integrations.ContentHub
import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.data.integrations.trakt.TraktService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import com.iptvdoom.app.domain.integrations.MetaPreview
import com.iptvdoom.app.util.AppException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Colección importada de Nuvio (pantalla Colecciones de la app Nuvio o nuvio.tv). */
data class NuvioCollection(
    val id: String,
    val title: String,
    val folders: List<NuvioFolder>,
    val backdrop: String?,
    val pinned: Boolean,
)

/** Carpeta de una colección: un tile con portada que abre varias filas. */
data class NuvioFolder(
    val id: String,
    val title: String,
    /** Horizontal (LANDSCAPE) o póster vertical. */
    val landscape: Boolean,
    val hideTitle: Boolean,
    val cover: String?,
    val logo: String?,
    val focusGif: String?,
    val heroBackdrop: String?,
    val emoji: String?,
    val sources: List<NuvioSource>,
)

/**
 * Fuente de una fila. Lo normal es una consulta TMDB Discover con filtros;
 * también puede apuntar a una lista/colección de TMDb o a un catálogo de un
 * addon Stremio instalado (addonId + catalogId).
 */
data class NuvioSource(
    val id: String,
    val title: String,
    val provider: String,
    /** "movie" o "series" (como en el resto de la app). */
    val type: String,
    val tmdbSourceType: String?,
    val tmdbId: String?,
    val traktListId: String?,
    val sortBy: String?,
    val filters: Map<String, String>,
    val addonId: String?,
    val catalogId: String?,
)

/**
 * Importa y guarda las colecciones de Nuvio (el JSON que copia el botón
 * "Copiar JSON" de Nuvio) y carga sus filas desde TMDb en español latino.
 * Se guarda el JSON original tal cual, así se puede volver a leer aunque
 * Nuvio añada campos nuevos.
 */
@Singleton
class NuvioCollectionsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdb: TmdbProvider,
    private val hub: ContentHub,
    private val client: OkHttpClient,
    private val trakt: TraktService,
) {
    private val file get() = File(context.filesDir, "nuvio_collections.json")
    private val lock = Mutex()
    private val _collections = MutableStateFlow<List<NuvioCollection>?>(null)
    /** null = aún sin leer del disco. */
    val collections: StateFlow<List<NuvioCollection>?> = _collections.asStateFlow()

    /** Español latino para títulos y sinopsis. */
    private val language = "es-MX"
    private val img = "https://image.tmdb.org/t/p"

    suspend fun load(): List<NuvioCollection> = lock.withLock {
        _collections.value ?: readAll().map(::parseCollection).also { _collections.value = it }
    }

    fun folder(collectionId: String, folderId: String): Pair<NuvioCollection, NuvioFolder>? =
        _collections.value?.firstOrNull { it.id == collectionId }?.let { c ->
            c.folders.firstOrNull { it.id == folderId }?.let { c to it }
        }

    /** Importa desde texto JSON. Devuelve cuántas colecciones se añadieron o actualizaron. */
    suspend fun importText(text: String): Int = lock.withLock {
        val incoming = extractCollections(text.trim())
        if (incoming.isEmpty()) throw AppException("El archivo no contiene colecciones de Nuvio.")
        val current = readAll().associateBy { it.optString("id") }.toMutableMap()
        incoming.forEach { current[it.optString("id")] = it }
        writeAll(current.values.toList())
        _collections.value = current.values.map(::parseCollection)
        incoming.size
    }

    suspend fun importUri(uri: Uri): Int {
        val text = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } ?: throw AppException("No se pudo leer el archivo.")
        return importText(text)
    }

    suspend fun importUrl(url: String): Int {
        val text = withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url.trim()).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw AppException("El enlace respondió HTTP ${r.code}.")
                r.body?.string().orEmpty()
            }
        }
        return importText(text)
    }

    /** Quita una carpeta por su posición (los ids de Nuvio pueden repetirse). */
    suspend fun deleteFolder(collectionId: String, index: Int) = lock.withLock {
        val all = readAll()
        all.firstOrNull { it.optString("id") == collectionId }?.let { c ->
            val folders = c.optJSONArray("folders") ?: return@let
            if (index in 0 until folders.length()) folders.remove(index)
        }
        writeAll(all)
        _collections.value = all.map(::parseCollection)
    }

    suspend fun delete(id: String) = lock.withLock {
        val left = readAll().filter { it.optString("id") != id }
        writeAll(left)
        _collections.value = left.map(::parseCollection)
    }

    /**
     * Una página de una fila. [page] empieza en 1. Lista vacía = no hay más.
     */
    suspend fun items(source: NuvioSource, page: Int = 1): List<MetaPreview> {
        if (source.addonId != null || source.catalogId != null) return addonItems(source, page)
        if (source.provider == "trakt") return traktItems(source, page)
        if (source.provider != "tmdb") return emptyList()
        if (!tmdb.isConfigured()) throw AppException("Estas colecciones vienen de TMDb: añade tu clave de TMDb en Servicios.")
        val tv = source.type == "series"
        val kind = if (tv) "tv" else "movie"
        val json = when (source.tmdbSourceType?.uppercase()) {
            "LIST" -> source.tmdbId?.let { tmdb.request("/list/$it", mapOf("language" to language, "page" to "$page")) }
            "COLLECTION" -> if (page > 1) null else source.tmdbId?.let { tmdb.request("/collection/$it", mapOf("language" to language)) }
            "TRENDING" -> tmdb.request("/trending/$kind/week", mapOf("language" to language, "page" to "$page"))
            else -> tmdb.request("/discover/$kind", discoverParams(source, tv, page))
        } ?: return emptyList()
        val arr = json.optJSONArray("results") ?: json.optJSONArray("items") ?: json.optJSONArray("parts") ?: JSONArray()
        var rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        // Sagas de TMDb: en orden de estreno (TMDb no las ordena)
        if (json.has("parts")) rows = rows.sortedBy { it.optString("release_date").ifBlank { "9999" } }
        return rows.mapNotNull { r -> toMeta(r, tv) }
    }

    private fun toMeta(r: JSONObject, tv: Boolean): MetaPreview? = run {
            val id = r.optInt("id").takeIf { it > 0 } ?: return@run null
            // En listas mezcladas cada elemento trae su propio media_type
            val isTv = when (r.optString("media_type")) { "tv" -> true; "movie" -> false; else -> tv }
            val date = r.optString(if (isTv) "first_air_date" else "release_date")
            MetaPreview(
                id = "tmdb:$id",
                type = if (isTv) "series" else "movie",
                name = r.optString(if (isTv) "name" else "title").ifBlank { r.optString(if (isTv) "original_name" else "original_title") },
                poster = r.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w342$it" },
                landscape = false,
                description = r.optString("overview").takeIf { it.isNotBlank() },
                releaseInfo = date.take(4).takeIf { it.length == 4 },
                rating = r.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 }?.let { String.format("%.1f", it) },
            )
    }

    /** Lista pública de Trakt: ids de Trakt y ficha de cada título desde TMDb. */
    private suspend fun traktItems(source: NuvioSource, page: Int): List<MetaPreview> {
        val listId = source.traktListId ?: return emptyList()
        if (!tmdb.isConfigured()) return emptyList()
        val ids = runCatching { trakt.publicListTmdbIds(listId, page) }.getOrElse {
            // Sin Client ID de Trakt la fila simplemente no se muestra
            if (page == 1) return emptyList() else throw it
        }
        return coroutineScope {
            ids.map { (id, tv) ->
                async {
                    runCatching {
                        tmdb.request("/${if (tv) "tv" else "movie"}/$id", mapOf("language" to language))
                            ?.let { toMeta(it, tv) }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }
    }

    private fun discoverParams(s: NuvioSource, tv: Boolean, page: Int): Map<String, String?> {
        val f = s.filters
        val p = linkedMapOf<String, String?>(
            "language" to language,
            "page" to "$page",
            "include_adult" to "false",
            "sort_by" to adaptSort(s.sortBy, tv),
        )
        // Nuvio usa nombres camelCase; TMDb, snake_case con puntos.
        val dateField = if (tv) "first_air_date" else "primary_release_date"
        val map = mapOf(
            "withGenres" to "with_genres",
            "withoutGenres" to "without_genres",
            "releaseDateGte" to "$dateField.gte",
            "releaseDateLte" to "$dateField.lte",
            "voteAverageGte" to "vote_average.gte",
            "voteAverageLte" to "vote_average.lte",
            "voteCountGte" to "vote_count.gte",
            "withOriginalLanguage" to "with_original_language",
            "withOriginCountry" to "with_origin_country",
            "withKeywords" to "with_keywords",
            "withoutKeywords" to "without_keywords",
            "withCompanies" to "with_companies",
            "withoutCompanies" to "without_companies",
            "withNetworks" to "with_networks",
            "watchRegion" to "watch_region",
            "withWatchProviders" to "with_watch_providers",
            "withoutWatchProviders" to "without_watch_providers",
        )
        f.forEach { (k, v) -> map[k]?.let { p[it] = v } }
        f["year"]?.let { p[if (tv) "first_air_date_year" else "primary_release_year"] = it }
        if (!tv) p.remove("with_networks")
        return p
    }

    /** Algunos órdenes de películas no existen para series en TMDb. */
    private fun adaptSort(sort: String?, tv: Boolean): String {
        val s = sort?.takeIf { it.isNotBlank() } ?: "popularity.desc"
        if (!tv) return s.replace("first_air_date", "primary_release_date")
        return s.replace("primary_release_date", "first_air_date").replace("release_date", "first_air_date")
            .replace("revenue", "popularity")
    }

    /** Catálogo de un addon Stremio instalado con el mismo id de catálogo. */
    private suspend fun addonItems(source: NuvioSource, page: Int): List<MetaPreview> {
        val catId = source.catalogId ?: return emptyList()
        val match = hub.catalogs().firstOrNull { (_, ref) -> ref.id == catId && ref.type == source.type }
            ?: hub.catalogs().firstOrNull { (_, ref) -> ref.id == catId }
            ?: throw AppException("Esta fila necesita un addon que no tienes instalado (${source.addonId ?: catId}).")
        val (src, ref) = match
        return src.catalog(ref, skip = (page - 1) * 100).takeIf { page == 1 || it.isNotEmpty() }.orEmpty()
    }

    // --- Lectura y guardado ------------------------------------------------

    /** Acepta un arreglo de colecciones, {"collections":[…]} o una sola colección. */
    private fun extractCollections(text: String): List<JSONObject> {
        val parsed = runCatching { if (text.startsWith("[")) JSONArray(text) else JSONObject(text) }
            .getOrElse { throw AppException("No es un JSON válido de colecciones de Nuvio.") }
        val arr: JSONArray = when (parsed) {
            is JSONArray -> parsed
            is JSONObject -> parsed.optJSONArray("collections")
                ?: if (parsed.has("folders")) JSONArray().put(parsed) else JSONArray()
            else -> JSONArray()
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.has("folders") }
            .map { c -> if (c.optString("id").isBlank()) c.put("id", "collection-${c.optString("title").hashCode()}") else c }
    }

    private suspend fun readAll(): List<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    private suspend fun writeAll(list: List<JSONObject>) = withContext(Dispatchers.IO) {
        val arr = JSONArray().apply { list.forEach { put(it) } }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun parseCollection(c: JSONObject): NuvioCollection {
        val folders = c.optJSONArray("folders") ?: JSONArray()
        return NuvioCollection(
            id = c.optString("id"),
            title = c.str("title") ?: "Colección",
            folders = (0 until folders.length()).mapNotNull { folders.optJSONObject(it) }.map(::parseFolder)
                .let { list -> val seen = HashSet<String>(); list.mapIndexed { i, f -> if (seen.add(f.id)) f else f.copy(id = "${f.id}#$i") } },
            backdrop = c.str("backdropImageUrl"),
            pinned = c.optBoolean("pinToTop"),
        )
    }

    private fun parseFolder(f: JSONObject): NuvioFolder {
        val sources = f.optJSONArray("sources") ?: JSONArray()
        val catalogSources = f.optJSONArray("catalogSources") ?: JSONArray()
        val all = (0 until sources.length()).mapNotNull { sources.optJSONObject(it) } +
            (0 until catalogSources.length()).mapNotNull { catalogSources.optJSONObject(it) }
        return NuvioFolder(
            id = f.optString("id"),
            title = f.str("title") ?: "",
            landscape = f.optString("tileShape").equals("LANDSCAPE", true),
            hideTitle = f.optBoolean("hideTitle"),
            cover = f.str("coverImageUrl"),
            logo = f.str("titleLogoUrl"),
            focusGif = if (f.optBoolean("focusGifEnabled", true)) f.str("focusGifUrl") else null,
            heroBackdrop = f.str("heroBackdropUrl"),
            emoji = f.str("coverEmoji"),
            // Nuvio repite a veces el mismo id en filas distintas: la clave
            // de la lista tiene que ser única o Compose cierra la app.
            sources = all.mapIndexed { i, s -> parseSource(s).let { it.copy(id = "$i:${it.id}") } },
        )
    }

    private fun parseSource(s: JSONObject): NuvioSource {
        val filters = s.optJSONObject("filters")
        val fm = buildMap {
            filters?.keys()?.forEach { k ->
                if (!filters.isNull(k)) filters.opt(k)?.toString()?.takeIf { it.isNotBlank() }?.let { put(k, it) }
            }
        }
        val media = (s.str("mediaType") ?: s.str("type") ?: "MOVIE").uppercase()
        return NuvioSource(
            id = s.optString("id"),
            title = s.str("title") ?: s.str("name") ?: s.str("genre") ?: "",
            provider = (s.str("provider") ?: if (s.str("catalogId") != null) "addon" else "tmdb").lowercase(),
            type = if (media == "TV" || media == "SERIES" || media == "SHOW") "series" else "movie",
            tmdbSourceType = s.str("tmdbSourceType"),
            tmdbId = s.str("tmdbId"),
            traktListId = s.str("traktListId"),
            sortBy = s.str("sortBy"),
            filters = fm,
            addonId = s.str("addonId"),
            catalogId = s.str("catalogId"),
        )
    }
}
