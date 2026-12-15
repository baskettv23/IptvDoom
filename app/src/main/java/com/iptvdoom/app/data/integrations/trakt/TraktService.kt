package com.iptvdoom.app.data.integrations.trakt

import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.RawResponse
import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.domain.integrations.DeviceCode
import com.iptvdoom.app.domain.integrations.DeviceLoginState
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ScrobbleAction
import com.iptvdoom.app.domain.integrations.ServiceId
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.integrations.TrackingService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Trakt API v2 (https://api.trakt.tv). Requiere crear una aplicación gratuita
 * en trakt.tv/oauth/applications (redirect: urn:ietf:wg:oauth:2.0:oob) y
 * pegar su Client ID y Client Secret. El inicio de sesión usa el flujo de
 * dispositivo: ideal para TV (código + trakt.tv/activate).
 */
@Singleton
class TraktService @Inject constructor(
    private val http: IntegrationHttp,
    private val secrets: SecretStore,
) : TrackingService {

    override val id = ServiceId.TRAKT
    private val base = "https://api.trakt.tv"
    private val json = "application/json".toMediaType()
    private val refreshLock = Mutex()

    override suspend fun hasClientCredentials() =
        secrets.get(SecretKeys.TRAKT_CLIENT_ID) != null && secrets.get(SecretKeys.TRAKT_CLIENT_SECRET) != null

    override suspend fun isConnected() = secrets.get(SecretKeys.TRAKT_ACCESS) != null

    override suspend fun username() = secrets.get(SecretKeys.TRAKT_USER)

    private suspend fun clientId() = secrets.get(SecretKeys.TRAKT_CLIENT_ID)
        ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED, "Falta el Client ID")

    private suspend fun clientSecret() = secrets.get(SecretKeys.TRAKT_CLIENT_SECRET)
        ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED, "Falta el Client Secret")

    private suspend fun builder(path: String, auth: Boolean): Request.Builder {
        val b = Request.Builder().url(base + path)
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId())
        if (auth) {
            val token = validAccessToken()
            b.header("Authorization", "Bearer $token")
        }
        return b
    }

    /** Ejecuta una petición autenticada; si da 401, refresca el token una vez. */
    private suspend fun authed(path: String, body: JSONObject? = null): RawResponse {
        suspend fun send(): RawResponse {
            val b = builder(path, auth = true)
            if (body != null) b.post(body.toString().toRequestBody(json))
            return http.execute(id, b.build())
        }
        var resp = send()
        if (resp.code == 401 && refreshToken()) resp = send()
        if (!resp.ok) throw mapError(resp)
        return resp
    }

    /** Códigos HTTP documentados por Trakt. */
    private fun mapError(resp: RawResponse): IntegrationException {
        val kind = when (resp.code) {
            401, 403, 423 -> ErrorKind.INVALID_CREDENTIALS // token caducado, API key inválida, cuenta bloqueada
            404 -> ErrorKind.NOT_FOUND
            420 -> ErrorKind.LIMIT_REACHED                 // límite de cuenta (listas/colección) sin VIP
            426 -> ErrorKind.PREMIUM_REQUIRED              // requiere Trakt VIP
            429 -> ErrorKind.RATE_LIMITED
            in 500..599 -> ErrorKind.SERVICE_DOWN          // incluye 502/503/504/520-522 de Cloudflare
            else -> ErrorKind.UNKNOWN
        }
        return IntegrationException(id, kind, "HTTP ${resp.code}", retryAfterSeconds = resp.header("retry-after")?.toIntOrNull())
    }

    // ------------------------------------------------------------------
    // Sesión (flujo de dispositivo)
    // ------------------------------------------------------------------

    override suspend fun startDeviceLogin(): DeviceCode {
        clientSecret() // validar que está todo antes de pedir el código
        val req = builder("/oauth/device/code", auth = false)
            .post(JSONObject().put("client_id", clientId()).toString().toRequestBody(json)).build()
        val resp = http.execute(id, req)
        if (!resp.ok) throw mapError(resp)
        val j = JSONObject(resp.body)
        return DeviceCode(
            deviceCode = j.getString("device_code"),
            userCode = j.getString("user_code"),
            verificationUrl = j.optString("verification_url", "https://trakt.tv/activate"),
            expiresInSeconds = j.optInt("expires_in", 600),
            intervalSeconds = j.optInt("interval", 5),
        )
    }

    override suspend fun pollDeviceLogin(code: DeviceCode): DeviceLoginState {
        val body = JSONObject()
            .put("code", code.deviceCode)
            .put("client_id", clientId())
            .put("client_secret", clientSecret())
        val resp = http.execute(id, builder("/oauth/device/token", auth = false).post(body.toString().toRequestBody(json)).build())
        return when (resp.code) {
            200 -> {
                saveTokens(JSONObject(resp.body))
                runCatching { fetchUsername() }
                DeviceLoginState.AUTHORIZED
            }
            400 -> DeviceLoginState.PENDING
            404, 409, 410 -> DeviceLoginState.EXPIRED // código inválido, ya usado o caducado
            418 -> DeviceLoginState.DENIED
            429 -> DeviceLoginState.SLOW_DOWN
            else -> throw mapError(resp)
        }
    }

    private suspend fun saveTokens(j: JSONObject) {
        secrets.set(SecretKeys.TRAKT_ACCESS, j.getString("access_token"))
        secrets.set(SecretKeys.TRAKT_REFRESH, j.optString("refresh_token"))
        val created = j.optLong("created_at", System.currentTimeMillis() / 1000)
        secrets.set(SecretKeys.TRAKT_EXPIRES, ((created + j.optLong("expires_in", 7_776_000)) * 1000).toString())
    }

    private suspend fun validAccessToken(): String {
        val expires = secrets.get(SecretKeys.TRAKT_EXPIRES)?.toLongOrNull() ?: 0
        if (expires in 1 until System.currentTimeMillis() + 3600_000L) refreshToken()
        return secrets.get(SecretKeys.TRAKT_ACCESS)
            ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED, "Conecta tu cuenta de Trakt")
    }

    /** Renueva el token con el refresh_token. Devuelve false si hay que volver a conectar. */
    private suspend fun refreshToken(): Boolean = refreshLock.withLock {
        val refresh = secrets.get(SecretKeys.TRAKT_REFRESH) ?: return@withLock false
        val body = JSONObject()
            .put("refresh_token", refresh)
            .put("client_id", clientId())
            .put("client_secret", clientSecret())
            .put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob")
            .put("grant_type", "refresh_token")
        val resp = http.execute(id, builder("/oauth/token", auth = false).post(body.toString().toRequestBody(json)).build())
        if (resp.ok) {
            saveTokens(JSONObject(resp.body)); true
        } else {
            if (resp.code == 400 || resp.code == 401) {
                secrets.remove(SecretKeys.TRAKT_ACCESS, SecretKeys.TRAKT_REFRESH, SecretKeys.TRAKT_EXPIRES)
            }
            false
        }
    }

    private suspend fun fetchUsername() {
        val j = JSONObject(authed("/users/settings").body)
        j.optJSONObject("user")?.optString("username")?.let { secrets.set(SecretKeys.TRAKT_USER, it) }
    }

    override suspend fun logout() {
        val token = secrets.get(SecretKeys.TRAKT_ACCESS)
        if (token != null) runCatching {
            val body = JSONObject().put("token", token).put("client_id", clientId()).put("client_secret", clientSecret())
            http.execute(id, builder("/oauth/revoke", auth = false).post(body.toString().toRequestBody(json)).build())
        }
        secrets.remove(SecretKeys.TRAKT_ACCESS, SecretKeys.TRAKT_REFRESH, SecretKeys.TRAKT_EXPIRES, SecretKeys.TRAKT_USER)
    }

    // ------------------------------------------------------------------
    // Seguimiento
    // ------------------------------------------------------------------

    override suspend fun scrobble(action: ScrobbleAction, item: TrackedItem, progressPercent: Float) {
        val body = JSONObject().put("progress", progressPercent.coerceIn(0f, 100f).toDouble())
        when (item) {
            is TrackedItem.Movie -> {
                val ids = ids(item.tmdbId, item.imdbId) ?: throw IntegrationException(id, ErrorKind.NOT_FOUND, "Sin id TMDb/IMDb")
                body.put("movie", JSONObject().put("ids", ids))
            }
            is TrackedItem.Episode -> {
                val ids = ids(item.showTmdbId, item.showImdbId) ?: throw IntegrationException(id, ErrorKind.NOT_FOUND, "Sin id de la serie")
                body.put("show", JSONObject().put("ids", ids))
                body.put("episode", JSONObject().put("season", item.season).put("number", item.number))
            }
        }
        val path = when (action) {
            ScrobbleAction.START -> "/scrobble/start"
            ScrobbleAction.PAUSE -> "/scrobble/pause"
            ScrobbleAction.STOP -> "/scrobble/stop"
        }
        try {
            authed(path, body)
        } catch (e: IntegrationException) {
            // 409: ya se registró hace poco; no es un fallo para el usuario
            if (e.detail != "HTTP 409") throw e
        }
    }

    private fun ids(tmdb: Int?, imdb: String?): JSONObject? {
        if (tmdb == null && imdb == null) return null
        return JSONObject().apply {
            tmdb?.let { put("tmdb", it) }
            imdb?.let { put("imdb", it) }
        }
    }

    override suspend fun watchedMovieTmdbIds(): Set<Int> {
        val arr = JSONArray(authed("/sync/watched/movies").body.ifBlank { "[]" })
        return (0 until arr.length()).mapNotNull {
            arr.optJSONObject(it)?.optJSONObject("movie")?.optJSONObject("ids")?.optInt("tmdb", 0)?.takeIf { id -> id > 0 }
        }.toSet()
    }

    /**
     * Ids de TMDb de una lista pública de Trakt (colecciones de Nuvio).
     * Solo necesita el Client ID, no iniciar sesión.
     */
    suspend fun publicListTmdbIds(listId: String, page: Int): List<Pair<Int, Boolean>> {
        val resp = http.execute(id, builder("/lists/$listId/items?page=$page&limit=40", auth = false).build())
        if (resp.code !in 200..299) throw mapError(resp)
        val arr = JSONArray(resp.body.ifBlank { "[]" })
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
            val tv = o.optString("type") == "show"
            val obj = o.optJSONObject(if (tv) "show" else "movie") ?: return@mapNotNull null
            obj.optJSONObject("ids")?.optInt("tmdb", 0)?.takeIf { it > 0 }?.let { it to tv }
        }
    }

    /**
     * "Continuar viendo" de Trakt (lo empezado en cualquier dispositivo):
     * tipo ("movie"/"series"), id de TMDb (de la serie en episodios), % y etiqueta.
     */
    suspend fun playbackProgress(): List<TraktProgress> {
        if (!isConnected()) return emptyList()
        val arr = JSONArray(authed("/sync/playback?limit=20").body.ifBlank { "[]" })
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
            val pct = o.optDouble("progress", 0.0).toFloat()
            if (o.optString("type") == "episode") {
                val show = o.optJSONObject("show") ?: return@mapNotNull null
                val ep = o.optJSONObject("episode")
                val tmdb = show.optJSONObject("ids")?.optInt("tmdb", 0)?.takeIf { it > 0 } ?: return@mapNotNull null
                TraktProgress("series", tmdb, pct, show.optString("title") + (ep?.let { " · T${it.optInt("season")}E${it.optInt("number")}" } ?: ""))
            } else {
                val movie = o.optJSONObject("movie") ?: return@mapNotNull null
                val tmdb = movie.optJSONObject("ids")?.optInt("tmdb", 0)?.takeIf { it > 0 } ?: return@mapNotNull null
                TraktProgress("movie", tmdb, pct, movie.optString("title"))
            }
        }.distinctBy { it.type to it.tmdbId }
    }
}

data class TraktProgress(val type: String, val tmdbId: Int, val percent: Float, val label: String)
