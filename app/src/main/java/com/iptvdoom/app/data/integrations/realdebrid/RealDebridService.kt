package com.iptvdoom.app.data.integrations.realdebrid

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
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real-Debrid (API REST 1.0, https://api.real-debrid.com).
 * Autenticación: token privado de https://real-debrid.com/apitoken como Bearer.
 * Nota: el endpoint de disponibilidad instantánea (caché) está desactivado por
 * Real-Debrid, por eso aquí no se comprueba la caché antes de añadir.
 */
@Singleton
class RealDebridService @Inject constructor(
    private val http: IntegrationHttp,
    private val secrets: SecretStore,
) : DebridService {

    override val id = ServiceId.REAL_DEBRID
    private val base = "https://api.real-debrid.com/rest/1.0"

    override suspend fun isConfigured() = secrets.get(SecretKeys.RD_TOKEN) != null

    private suspend fun token() = secrets.get(SecretKeys.RD_TOKEN)
        ?: throw IntegrationException(id, ErrorKind.NOT_CONFIGURED)

    private suspend fun call(builder: Request.Builder): RawResponse {
        val resp = http.execute(id, builder.header("Authorization", "Bearer ${token()}").build())
        if (!resp.ok) throw mapError(resp)
        return resp
    }

    private suspend fun get(path: String) = call(Request.Builder().url(base + path))
    private suspend fun post(path: String, form: Map<String, String>) =
        call(Request.Builder().url(base + path).post(FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()))

    /** Traduce los error_code documentados de Real-Debrid. */
    private fun mapError(resp: RawResponse): IntegrationException {
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val code = json?.optInt("error_code", Int.MIN_VALUE) ?: Int.MIN_VALUE
        val name = json?.optString("error")
        val kind = when (code) {
            8, 12, 13 -> ErrorKind.INVALID_CREDENTIALS       // bad_token, login/clave incorrectos
            9, 14, 15, 22 -> ErrorKind.INVALID_CREDENTIALS   // sin permiso, cuenta bloqueada/no activada, IP no permitida
            20 -> ErrorKind.PREMIUM_REQUIRED                 // solo usuarios premium
            18, 21, 23, 36 -> ErrorKind.LIMIT_REACHED        // límite de hoster, descargas activas, tráfico, uso justo
            5, 34 -> ErrorKind.RATE_LIMITED                  // slow_down, too_many_requests
            7 -> ErrorKind.NOT_FOUND
            16, 24, 28, 29, 30, 35 -> ErrorKind.REJECTED     // hoster no soportado, archivo no disponible/no permitido/infractor
            17, 19, 25, -1 -> ErrorKind.SERVICE_DOWN         // mantenimiento, servicio no disponible
            Int.MIN_VALUE -> httpErrorKind(resp.code)
            else -> httpErrorKind(resp.code)
        }
        return IntegrationException(id, kind, name?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}")
    }

    override suspend fun account(): DebridAccount {
        val j = JSONObject(get("/user").body)
        val expiration = j.optString("expiration").takeIf { it.isNotBlank() }?.let { parseDate(it) }
        return DebridAccount(
            username = j.optString("username"),
            premium = j.optString("type") == "premium",
            expiresAt = expiration,
            plan = j.optString("type"),
        )
    }

    override suspend fun list(): List<DebridItem> {
        val arr = JSONArray(get("/torrents?limit=100").body.ifBlank { "[]" })
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { t ->
            val status = t.optString("status")
            DebridItem(
                id = t.optString("id"),
                name = t.optString("filename"),
                size = t.optLong("bytes"),
                ready = status == "downloaded",
                progress = t.optInt("progress"),
                status = statusLabel(status),
                files = emptyList(), // se cargan bajo demanda con files()
            )
        }
    }

    /** Archivos de un torrent; en RD los enlaces van en el mismo orden que los archivos seleccionados. */
    override suspend fun files(item: DebridItem): List<DebridFile> {
        val info = JSONObject(get("/torrents/info/${item.id}").body)
        val files = info.optJSONArray("files") ?: JSONArray()
        val links = info.optJSONArray("links") ?: JSONArray()
        var linkIndex = 0
        val out = ArrayList<DebridFile>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val selected = f.optInt("selected") == 1
            val link = if (selected && linkIndex < links.length()) links.optString(linkIndex++) else null
            if (selected) out += DebridFile(
                id = f.optString("id"),
                name = f.optString("path").substringAfterLast('/'),
                size = f.optLong("bytes"),
                link = link,
            )
        }
        return out
    }

    override suspend fun addMagnet(magnet: String): String {
        if (!magnet.startsWith("magnet:?")) throw IntegrationException(id, ErrorKind.REJECTED, "El enlace no es un magnet")
        val created = JSONObject(post("/torrents/addMagnet", mapOf("magnet" to magnet)).body)
        val torrentId = created.optString("id")
        // Seleccionar todos los archivos para que empiece la descarga
        post("/torrents/selectFiles/$torrentId", mapOf("files" to "all"))
        return torrentId
    }

    override suspend fun streamUrl(item: DebridItem, file: DebridFile): String {
        if (!item.ready) throw IntegrationException(id, ErrorKind.REJECTED, "El torrent aún no está descargado")
        val link = file.link ?: files(item).firstOrNull { it.id == file.id }?.link
            ?: throw IntegrationException(id, ErrorKind.NOT_FOUND, "Archivo sin enlace")
        val unrestricted = JSONObject(post("/unrestrict/link", mapOf("link" to link)).body)
        return unrestricted.optString("download").takeIf { it.isNotBlank() }
            ?: throw IntegrationException(id, ErrorKind.UNKNOWN, "Respuesta sin enlace de descarga")
    }

    override suspend fun delete(item: DebridItem) {
        call(Request.Builder().url("$base/torrents/delete/${item.id}").delete())
    }

    private fun statusLabel(s: String) = when (s) {
        "downloaded" -> "Listo"
        "downloading" -> "Descargando"
        "queued" -> "En cola"
        "magnet_conversion" -> "Convirtiendo magnet"
        "waiting_files_selection" -> "Esperando selección"
        "uploading", "compressing" -> "Procesando"
        "magnet_error", "error", "virus", "dead" -> "Error ($s)"
        else -> s
    }

    private fun parseDate(s: String): Long? = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(s.take(19))?.time
    }.getOrNull()
}
