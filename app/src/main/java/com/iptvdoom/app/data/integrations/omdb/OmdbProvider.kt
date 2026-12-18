package com.iptvdoom.app.data.integrations.omdb

import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.integrations.httpErrorKind
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.MediaKind
import com.iptvdoom.app.domain.integrations.MediaMetadata
import com.iptvdoom.app.domain.integrations.MediaQuery
import com.iptvdoom.app.domain.integrations.MetadataProvider
import com.iptvdoom.app.domain.integrations.ServiceId
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OMDb (https://www.omdbapi.com). Clave gratuita en omdbapi.com/apikey.aspx
 * (1000 peticiones/día). Se usa como respaldo de TMDb y aporta la nota IMDb.
 * OMDb responde HTTP 200 con {"Response":"False","Error":"…"} en los fallos.
 */
@Singleton
class OmdbProvider @Inject constructor(
    private val http: IntegrationHttp,
    private val secrets: SecretStore,
) : MetadataProvider {

    override val id = ServiceId.OMDB
    override val priority = 1

    override suspend fun isConfigured() = secrets.get(SecretKeys.OMDB_KEY) != null

    private suspend fun request(params: Map<String, String?>): JSONObject? {
        val key = secrets.get(SecretKeys.OMDB_KEY) ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED)
        val url = "https://www.omdbapi.com/".toHttpUrl().newBuilder().apply {
            addQueryParameter("apikey", key)
            params.forEach { (k, v) -> if (!v.isNullOrBlank()) addQueryParameter(k, v) }
        }.build()
        val resp = http.execute(id, Request.Builder().url(url).build())
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: throw IntegrationException(id, httpErrorKind(resp.code), "HTTP ${resp.code}")
        if (json.optString("Response") == "False") {
            val err = json.optString("Error")
            val kind = when {
                err.contains("API key", true) || err.contains("No API", true) -> ErrorKind.INVALID_CREDENTIALS
                err.contains("limit", true) -> ErrorKind.LIMIT_REACHED
                err.contains("not found", true) -> return null // sin resultado no es un error
                else -> if (resp.code == 401) ErrorKind.INVALID_CREDENTIALS else ErrorKind.REJECTED
            }
            throw IntegrationException(id, kind, err)
        }
        return json
    }

    private val rtCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Nota de Rotten Tomatoes ("93%") por id de IMDb, sacada de OMDb.
     * Null sin clave de OMDb o si el título no tiene nota. Se recuerda en memoria.
     */
    suspend fun rottenTomatoes(imdbId: String): String? {
        if (!imdbId.startsWith("tt") || !isConfigured()) return null
        rtCache[imdbId]?.let { return it.ifBlank { null } }
        val j = runCatching { request(mapOf("i" to imdbId.substringBefore(':'))) }.getOrNull() ?: return null
        val arr = j.optJSONArray("Ratings")
        val v = arr?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .firstOrNull { it.optString("Source").contains("Rotten", true) }?.optString("Value")
        }.orEmpty()
        rtCache[imdbId] = v
        return v.ifBlank { null }
    }

    override suspend fun test() {
        request(mapOf("i" to "tt0133093")) // The Matrix: comprobación mínima de la clave
    }

    override suspend fun lookup(query: MediaQuery): MediaMetadata? {
        val type = if (query.kind == MediaKind.MOVIE) "movie" else "series"
        val j = (if (query.imdbId != null) request(mapOf("i" to query.imdbId, "plot" to "short")) else null)
            ?: request(mapOf("t" to query.title, "y" to query.year?.toString(), "type" to type, "plot" to "short"))
            ?: (if (query.year != null) request(mapOf("t" to query.title, "type" to type, "plot" to "short")) else null)
            ?: return null
        fun field(n: String) = j.optString(n).takeIf { it.isNotBlank() && it != "N/A" }
        return MediaMetadata(
            title = field("Title") ?: query.title,
            year = field("Year")?.take(4)?.toIntOrNull(),
            overview = field("Plot"),
            posterUrl = field("Poster"),
            backdropUrl = null,
            rating = field("imdbRating")?.toDoubleOrNull(),
            genres = field("Genre"),
            runtimeMinutes = field("Runtime")?.substringBefore(' ')?.toIntOrNull(),
            imdbId = field("imdbID"),
            tmdbId = null,
            source = id,
        )
    }
}

/** "🍅 93%" fresco (60 % o más) o "🥀 45%" podrido, como en Rotten Tomatoes. */
fun rottenLabel(v: String?): String? {
    val n = v?.removeSuffix("%")?.toIntOrNull() ?: return null
    return (if (n >= 60) "🍅 " else "🥀 ") + "$n% Rotten Tomatoes"
}
