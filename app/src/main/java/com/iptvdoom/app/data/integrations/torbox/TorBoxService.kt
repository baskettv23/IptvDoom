package com.iptvdoom.app.data.integrations.torbox

import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.RawResponse
import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.integrations.httpErrorKind
import com.iptvdoom.app.domain.integrations.DebridAccount
import com.iptvdoom.app.domain.integrations.DebridFile
import com.iptvdoom.app.domain.integrations.DebridItem
import com.iptvdoom.app.domain.integrations.DebridService
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TorBox (https://api.torbox.app/v1/api). Clave de API en torbox.app › Settings.
 * Respuestas con sobre { success, error, detail, data }: se decide por "error",
 * no por el código HTTP.
 */
@Singleton
class TorBoxService @Inject constructor(
    private val http: IntegrationHttp,
    private val secrets: SecretStore,
) : DebridService {

    override val id = ServiceId.TORBOX
    private val base = "https://api.torbox.app/v1/api"

    override suspend fun isConfigured() = secrets.get(SecretKeys.TORBOX_KEY) != null

    private suspend fun key() = secrets.get(SecretKeys.TORBOX_KEY)
        ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED)

    /** Ejecuta y devuelve "data" si success; si no, lanza el error mapeado. */
    private suspend fun call(builder: Request.Builder): Any? {
        val resp = http.execute(id, builder.header("Authorization", "Bearer ${key()}").build())
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        if (json == null) {
            if (resp.ok) return null
            throw IntegrationException(id, httpErrorKind(resp.code), "HTTP ${resp.code}")
        }
        if (!json.optBoolean("success", resp.ok) || (!json.isNull("error") && json.optString("error").isNotBlank())) {
            throw mapError(json, resp)
        }
        return json.opt("data")
    }

    /** Códigos de error documentados por TorBox. */
    private fun mapError(json: JSONObject, resp: RawResponse): IntegrationException {
        val code = json.optString("error")
        val kind = when (code) {
            "NO_AUTH", "BAD_TOKEN", "AUTH_ERROR", "OAUTH_VERIFICATION_ERROR", "INVALID_DEVICE", "NOT_OWNER" ->
                ErrorKind.INVALID_CREDENTIALS
            "PLAN_RESTRICTED_FEATURE" -> ErrorKind.PREMIUM_REQUIRED
            "DOWNLOAD_TOO_LARGE", "ACTIVE_LIMIT", "MONTHLY_LIMIT", "COOLDOWN_LIMIT" -> ErrorKind.LIMIT_REACHED
            "ITEM_NOT_FOUND", "ENDPOINT_NOT_FOUND" -> ErrorKind.NOT_FOUND
            "BOZO_TORRENT", "INVALID_LINK", "UNSUPPORTED_SITE", "LINK_OFFLINE", "DOWNLOAD_NOT_CACHED",
            "NOT_CACHED", "INVALID_HASH", "DUPLICATE_ITEM", "INVALID_OPTION", "MISSING_REQUIRED_OPTION",
            "VENDOR_DISABLED", "TEMPORARILY_DISABLED" -> ErrorKind.REJECTED
            "DATABASE_ERROR", "DOWNLOAD_SERVER_ERROR", "NO_SERVERS_AVAILABLE_ERROR", "REDIRECT_ERROR",
            "STREAM_INFO_ERROR", "UNKNOWN_ERROR" -> ErrorKind.SERVICE_DOWN
            else -> if (resp.code == 429) ErrorKind.RATE_LIMITED else httpErrorKind(resp.code)
        }
        val detail = json.optString("detail").takeIf { it.isNotBlank() } ?: code
        return IntegrationException(id, kind, detail, retryAfterSeconds = resp.header("retry-after")?.toIntOrNull())
    }

    override suspend fun account(): DebridAccount {
        val d = call(Request.Builder().url("$base/user/me")) as? JSONObject
            ?: throw IntegrationException(id, ErrorKind.UNKNOWN, "Sin datos de cuenta")
        val plan = d.optInt("plan", 0)
        return DebridAccount(
            username = d.optString("email").ifBlank { "Cuenta TorBox" },
            premium = plan > 0,
            expiresAt = d.optString("premium_expires_at").takeIf { it.isNotBlank() && it != "null" }?.let(::parseDate),
            plan = when (plan) { 0 -> "Gratis"; 1 -> "Essential"; 2 -> "Pro"; 3 -> "Standard"; else -> "Plan $plan" },
        )
    }

    override suspend fun list(): List<DebridItem> {
        val arr = call(Request.Builder().url("$base/torrents/mylist?bypass_cache=true")) as? JSONArray ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { t ->
            val files = t.optJSONArray("files") ?: JSONArray()
            val ready = t.optBoolean("download_finished") && t.optBoolean("download_present", true)
            DebridItem(
                id = t.optString("id"),
                name = t.optString("name"),
                size = t.optLong("size"),
                ready = ready,
                progress = (t.optDouble("progress", 0.0) * 100).toInt().coerceIn(0, 100),
                status = if (ready) "Listo" else t.optString("download_state").replace('_', ' '),
                files = (0 until files.length()).mapNotNull { files.optJSONObject(it) }.map { f ->
                    DebridFile(
                        id = f.optString("id"),
                        name = f.optString("short_name").ifBlank { f.optString("name").substringAfterLast('/') },
                        size = f.optLong("size"),
                    )
                },
            )
        }
    }

    override suspend fun files(item: DebridItem): List<DebridFile> = item.files

    override suspend fun addMagnet(magnet: String): String {
        if (!magnet.startsWith("magnet:?")) throw IntegrationException(id, ErrorKind.REJECTED, "El enlace no es un magnet")
        // createtorrent exige multipart/form-data
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("magnet", magnet)
            .addFormDataPart("seed", "1")
            .addFormDataPart("as_queued", "false")
            .build()
        val d = call(Request.Builder().url("$base/torrents/createtorrent").post(body)) as? JSONObject
        return d?.optString("torrent_id").orEmpty()
    }

    override suspend fun streamUrl(item: DebridItem, file: DebridFile): String {
        if (!item.ready) throw IntegrationException(id, ErrorKind.REJECTED, "La descarga aún no ha terminado")
        // requestdl recibe la clave como parámetro "token"
        val url = "$base/torrents/requestdl".toHttpUrl().newBuilder()
            .addQueryParameter("token", key())
            .addQueryParameter("torrent_id", item.id)
            .addQueryParameter("file_id", file.id)
            .build()
        return (call(Request.Builder().url(url)) as? String)?.takeIf { it.startsWith("http") }
            ?: throw IntegrationException(id, ErrorKind.UNKNOWN, "Respuesta sin enlace")
    }

    override suspend fun delete(item: DebridItem) {
        val json = JSONObject().put("torrent_id", item.id.toLongOrNull() ?: item.id).put("operation", "delete")
        call(
            Request.Builder().url("$base/torrents/controltorrent")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
        )
    }

    private fun parseDate(s: String): Long? = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(s.take(19))?.time
    }.getOrNull()
}
