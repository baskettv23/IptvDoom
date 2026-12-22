package com.iptvdoom.app.data.integrations.tmdb

import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.RawResponse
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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TMDb API v3 (https://api.themoviedb.org/3). Acepta la "API Key (v3)" o el
 * "Read Access Token (v4)"; este último se envía como Bearer.
 * Fichas en español (es-ES) con respaldo al idioma original.
 */
@Singleton
class TmdbProvider @Inject constructor(
    private val http: IntegrationHttp,
    private val secrets: SecretStore,
) : MetadataProvider {

    override val id = ServiceId.TMDB
    override val priority = 0
    private val base = "https://api.themoviedb.org/3"
    private val img = "https://image.tmdb.org/t/p"

    override suspend fun isConfigured() = secrets.get(SecretKeys.TMDB_KEY) != null

    /** También lo usa TmdbContentSource (catálogos). */
    internal suspend fun request(path: String, params: Map<String, String?>): JSONObject {
        val key = secrets.get(SecretKeys.TMDB_KEY) ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED)
        val isBearer = key.startsWith("eyJ") // token v4 (JWT)
        val url: HttpUrl = "$base$path".toHttpUrl().newBuilder().apply {
            if (!isBearer) addQueryParameter("api_key", key)
            params.forEach { (k, v) -> if (!v.isNullOrBlank()) addQueryParameter(k, v) }
        }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json").apply {
            if (isBearer) header("Authorization", "Bearer $key")
        }.build()
        val resp = http.execute(id, req)
        if (!resp.ok) throw mapError(resp)
        return JSONObject(resp.body)
    }

    /** GET JSON a otra web pública (TVmaze, Cinemeta) para completar ids. */
    internal suspend fun publicJson(url: String): String? = runCatching {
        val resp = http.execute(id, Request.Builder().url(url).header("Accept", "application/json").build())
        resp.body.takeIf { resp.ok }
    }.getOrNull()

    /** status_code documentados de TMDb. */
    private fun mapError(resp: RawResponse): IntegrationException {
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val code = json?.optInt("status_code", -1) ?: -1
        val kind = when (code) {
            3, 7, 10, 14, 30, 31, 33, 35, 36 -> ErrorKind.INVALID_CREDENTIALS // clave inválida/suspendida/sin permiso
            6, 34, 37 -> ErrorKind.NOT_FOUND
            25 -> ErrorKind.RATE_LIMITED
            9, 11, 15, 24, 43, 46 -> ErrorKind.SERVICE_DOWN
            else -> httpErrorKind(resp.code)
        }
        return IntegrationException(
            id, kind, json?.optString("status_message")?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}",
            retryAfterSeconds = resp.header("retry-after")?.toIntOrNull(),
        )
    }

    override suspend fun test() {
        request("/configuration", emptyMap())
    }

    override suspend fun lookup(query: MediaQuery): MediaMetadata? {
        val movie = query.kind == MediaKind.MOVIE
        // 1) Buscar por id IMDb si lo tenemos (más preciso)
        val tmdbId: Int = query.imdbId?.let { imdb ->
            val found = request("/find/$imdb", mapOf("external_source" to "imdb_id"))
            found.optJSONArray(if (movie) "movie_results" else "tv_results")?.optJSONObject(0)?.optInt("id")
        } ?: run {
            // 2) Buscar por título (con año si hay); si no hay resultado, sin año
            val path = if (movie) "/search/movie" else "/search/tv"
            val yearParam = if (movie) "year" else "first_air_date_year"
            suspend fun first(withYear: Boolean): Int? = request(
                path,
                mapOf("query" to query.title, "language" to "es-ES", yearParam to if (withYear) query.year?.toString() else null),
            ).optJSONArray("results")?.optJSONObject(0)?.optInt("id")
            (if (query.year != null) first(true) else null) ?: first(false)
        } ?: return null

        // 3) Ficha completa con ids externos
        val d = request(
            if (movie) "/movie/$tmdbId" else "/tv/$tmdbId",
            mapOf("language" to "es-ES", "append_to_response" to "external_ids"),
        )
        val date = d.optString(if (movie) "release_date" else "first_air_date")
        val genres = d.optJSONArray("genres")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name") }.joinToString(", ")
        }
        val runtime = if (movie) d.optInt("runtime", 0)
        else d.optJSONArray("episode_run_time")?.optInt(0, 0) ?: 0
        return MediaMetadata(
            title = d.optString(if (movie) "title" else "name"),
            year = date.take(4).toIntOrNull(),
            overview = d.optString("overview").takeIf { it.isNotBlank() },
            posterUrl = d.optString("poster_path").takeIf { it.startsWith("/") }?.let { "$img/w500$it" },
            backdropUrl = d.optString("backdrop_path").takeIf { it.startsWith("/") }?.let { "$img/w1280$it" },
            rating = d.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 },
            genres = genres?.takeIf { it.isNotBlank() },
            runtimeMinutes = runtime.takeIf { it > 0 },
            imdbId = d.optString("imdb_id").takeIf { it.startsWith("tt") }
                ?: d.optJSONObject("external_ids")?.optString("imdb_id")?.takeIf { it.startsWith("tt") },
            tmdbId = tmdbId,
            source = id,
        )
    }
}
