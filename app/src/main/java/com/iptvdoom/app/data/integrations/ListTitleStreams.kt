package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.integrations.stremio.StremioClient
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.util.AppException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Busca en Torrentio y Comet (todas sus instancias: TorBox y Real-Debrid) una
 * película o serie que viene de la lista IPTV. Primero obtiene el id IMDb del
 * título (TMDb si está configurado; si no, el buscador público de Cinemeta).
 */
@Singleton
class ListTitleStreams @Inject constructor(
    private val metadata: MetadataRepository,
    private val stremio: StremioClient,
    private val hub: ContentHub,
    private val ranker: StreamRanker,
) {
    private val imdbCache = HashMap<String, String>()

    /** Solo Torrentio y Comet ("Torrentio · TB", "Comet · RD"…). */
    private fun isTorrentioOrComet(name: String): Boolean {
        val n = name.lowercase()
        return "torrentio" in n || "comet" in n
    }

    suspend fun imdbId(key: String, rawTitle: String, kind: MediaKind, known: String? = null): String {
        known?.takeIf { it.startsWith("tt") }?.let { return it }
        imdbCache[key]?.let { return it }
        // 1) TMDb/OMDb (entiende títulos en español)
        val fromMeta = runCatching { metadata.forItem(key, rawTitle, kind) }.getOrNull()?.imdbId
        val id = fromMeta ?: cinemeta(rawTitle, kind)
            ?: throw AppException("No encontré «${TitleParser.parse(rawTitle).first}» en IMDb. Añade tu clave de TMDb en Servicios para mejorar la búsqueda.")
        imdbCache[key] = id
        return id
    }

    private suspend fun cinemeta(rawTitle: String, kind: MediaKind): String? {
        val (title, year) = TitleParser.parse(rawTitle)
        val type = if (kind == MediaKind.MOVIE) "movie" else "series"
        val q = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        val json = runCatching {
            stremio.getJson("Cinemeta", "https://v3-cinemeta.strem.io/catalog/$type/top/search=$q.json")
        }.getOrNull() ?: return null
        val metas = json.optJSONArray("metas") ?: return null
        val candidates = (0 until metas.length()).mapNotNull { metas.optJSONObject(it) }
            .filter { it.optString("id").startsWith("tt") }
        if (candidates.isEmpty()) return null
        val byYear = year?.let { y ->
            candidates.firstOrNull { (it.optString("releaseInfo").take(4).toIntOrNull() ?: it.optInt("year")) == y }
        }
        return (byYear ?: candidates.first()).optString("id")
    }

    /** Streams de Torrentio y Comet ordenados (latino primero, 4K ≤ tamaño máximo). */
    suspend fun streams(imdb: String, kind: MediaKind, season: Int? = null, episode: Int? = null): Found {
        val type = if (kind == MediaKind.MOVIE) "movie" else "series"
        val id = if (kind != MediaKind.MOVIE && season != null && episode != null) "$imdb:$season:$episode" else imdb
        val raw = hub.streams(type, id) { isTorrentioOrComet(it.name) }
        val ranked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { ranker.rank(raw.streams) }
        return Found(type, id, ranked, raw.errors)
    }

    data class Found(val type: String, val id: String, val ranked: RankedStreams, val errors: List<String>)
}
