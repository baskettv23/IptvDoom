package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.MetadataCacheEntity
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.domain.integrations.MediaMetadata
import com.iptvdoom.app.domain.integrations.MediaQuery
import com.iptvdoom.app.domain.integrations.MetadataProvider
import com.iptvdoom.app.domain.integrations.ServiceId
import javax.inject.Inject
import javax.inject.Singleton

/** Limpia los nombres típicos de listas IPTV para buscarlos en TMDb/OMDb. */
object TitleParser {
    private val yearRegex = Regex("""[(\[]?\b(19[2-9]\d|20[0-4]\d)\b[)\]]?""")
    private val noise = Regex(
        """(?i)\b(4k|uhd|fhd|hd|sd|1080p|720p|2160p|hevc|h\.?265|x26[45]|hdr|dual|lat(ino)?|cast(ellano)?|subt?(itulado)?|vose|multi|esp(añol)?|eng|bluray|web-?dl|webrip|dvdrip)\b"""
    )

    /** Devuelve (título limpio, año o null). */
    fun parse(raw: String): Pair<String, Int?> {
        var s = raw
            .replace(Regex("""^\s*[|\[(]?[A-Z]{2,3}[|\])]?\s*[-:|]\s*"""), "") // "ES - ", "|LAT| "
            .replace(Regex("""\[[^\]]*]"""), " ")
        val year = yearRegex.findAll(s).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
        if (year != null) s = s.replace(yearRegex, " ")
        s = s.replace(noise, " ").replace(Regex("""[._]"""), " ").replace(Regex("""\s{2,}"""), " ")
            .trim(' ', '-', '|', ':', '(', ')')
        return (s.ifBlank { raw.trim() }) to year
    }
}

/**
 * Fichas de películas y series. Consulta los proveedores por prioridad
 * (TMDb y luego OMDb) y guarda el resultado en Room 7 días; los "no
 * encontrado" se recuerdan 3 días para no gastar cuota.
 */
@Singleton
class MetadataRepository @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards MetadataProvider>,
    db: AppDatabase,
) {
    private val dao = db.metadataDao()
    // 7 días: así los cambios de TMDb (sinopsis, póster, nota) llegan pronto
    private val ttlFound = 7L * 24 * 3600_000
    private val ttlMissing = 3L * 24 * 3600_000

    suspend fun anyConfigured(): Boolean = providers.any { it.isConfigured() }

    /** Olvida todas las fichas guardadas: se vuelven a pedir al abrirlas. */
    suspend fun clearCache() = dao.clear()

    /**
     * @param key clave del elemento (canal/película/serie) para la caché.
     * Devuelve null si no hay proveedores configurados o no hay resultado.
     * Los errores de clave/servicio se propagan para mostrarlos al usuario.
     */
    suspend fun forItem(key: String, rawTitle: String, kind: MediaKind, forceRefresh: Boolean = false): MediaMetadata? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) dao.get(key)?.let { c ->
            val ttl = if (c.source == "NONE") ttlMissing else ttlFound
            if (now - c.fetchedAt < ttl) return c.toDomain()
        }
        val (title, year) = TitleParser.parse(rawTitle)
        val query = MediaQuery(title, year, kind)
        var lastError: IntegrationException? = null
        var configured = false
        for (p in providers.sortedBy { it.priority }) {
            if (!p.isConfigured()) continue
            configured = true
            try {
                val result = p.lookup(query)
                if (result != null) {
                    dao.put(result.toEntity(key, now))
                    return result
                }
            } catch (e: IntegrationException) {
                lastError = e // probar el siguiente proveedor
            }
        }
        if (!configured) return null
        if (lastError != null && lastError.kind != ErrorKind.NOT_FOUND) throw lastError
        dao.put(MetadataCacheEntity(key, title, year, null, null, null, null, null, null, null, null, "NONE", now))
        return null
    }

    suspend fun clearCache() = dao.clear()

    private fun MetadataCacheEntity.toDomain(): MediaMetadata? = if (source == "NONE") null else MediaMetadata(
        title, year, overview, posterUrl, backdropUrl, rating, genres, runtimeMinutes, imdbId, tmdbId,
        runCatching { ServiceId.valueOf(source) }.getOrDefault(ServiceId.TMDB),
    )

    private fun MediaMetadata.toEntity(key: String, now: Long) = MetadataCacheEntity(
        key, title, year, overview, posterUrl, backdropUrl, rating, genres, runtimeMinutes, imdbId, tmdbId, source.name, now,
    )
}
