package com.iptvdoom.app.data.integrations.stremio

import com.iptvdoom.app.data.integrations.IntegrationHttp
import com.iptvdoom.app.data.integrations.httpErrorKind
import com.iptvdoom.app.domain.integrations.ErrorKind
import com.iptvdoom.app.domain.integrations.IntegrationException
import com.iptvdoom.app.domain.integrations.ServiceId
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/*
 * Implementación cliente del protocolo de addons de Stremio (documentado y
 * publicado con licencia MIT): un addon es un servidor HTTP que sirve
 * /manifest.json y responde a /{resource}/{type}/{id}.json (resource =
 * catalog, meta, stream…). Los catálogos admiten parámetros extra en
 * /catalog/{type}/{id}/{extra}.json (search, genre, skip).
 */

data class ResourceDef(val name: String, val types: List<String>?, val idPrefixes: List<String>?)

data class CatalogExtra(val name: String, val isRequired: Boolean, val options: List<String>)

data class CatalogDef(val type: String, val id: String, val name: String, val extras: List<CatalogExtra>)

/** Manifiesto de un addon ya interpretado. */
data class AddonManifest(
    val id: String,
    val version: String,
    val name: String,
    val description: String?,
    val logo: String?,
    val types: List<String>,
    val idPrefixes: List<String>?,
    val resources: List<ResourceDef>,
    val catalogs: List<CatalogDef>,
    val configurable: Boolean,
    val configurationRequired: Boolean,
    val raw: String,
) {
    /** ¿El addon atiende este recurso para este tipo e id? (reglas del protocolo) */
    fun handles(resource: String, type: String, id: String): Boolean {
        val r = resources.firstOrNull { it.name == resource } ?: return false
        val types = r.types ?: this.types
        val prefixes = r.idPrefixes ?: this.idPrefixes
        if (type !in types) return false
        return prefixes.isNullOrEmpty() || prefixes.any { id.startsWith(it) }
    }

    companion object {
        fun parse(json: String): AddonManifest {
            val j = JSONObject(json)
            val types = j.optJSONArray("types").strings()
            val prefixes = j.optJSONArray("idPrefixes")?.strings()
            val resources = ArrayList<ResourceDef>()
            j.optJSONArray("resources")?.let { arr ->
                for (i in 0 until arr.length()) {
                    when (val r = arr.get(i)) {
                        is String -> resources += ResourceDef(r, null, null)
                        is JSONObject -> resources += ResourceDef(
                            r.optString("name"),
                            r.optJSONArray("types")?.strings(),
                            r.optJSONArray("idPrefixes")?.strings(),
                        )
                    }
                }
            }
            val catalogs = ArrayList<CatalogDef>()
            j.optJSONArray("catalogs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val extras = ArrayList<CatalogExtra>()
                    // Formato nuevo: extra[] ; formato antiguo: extraSupported/extraRequired
                    c.optJSONArray("extra")?.let { ex ->
                        for (k in 0 until ex.length()) {
                            val e = ex.optJSONObject(k) ?: continue
                            extras += CatalogExtra(e.optString("name"), e.optBoolean("isRequired"), e.optJSONArray("options").strings())
                        }
                    }
                    val required = c.optJSONArray("extraRequired").strings()
                    c.optJSONArray("extraSupported").strings().forEach { n ->
                        if (extras.none { it.name == n }) extras += CatalogExtra(n, n in required, emptyList())
                    }
                    catalogs += CatalogDef(c.optString("type"), c.optString("id"), c.optString("name").ifBlank { c.optString("id") }, extras)
                }
            }
            val hints = j.optJSONObject("behaviorHints")
            if (j.optString("id").isBlank() || resources.isEmpty()) {
                throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.REJECTED, "El manifiesto no tiene id o recursos")
            }
            return AddonManifest(
                id = j.optString("id"),
                version = j.optString("version"),
                name = j.optString("name").ifBlank { j.optString("id") },
                description = j.optString("description").takeIf { it.isNotBlank() },
                logo = j.optString("logo").takeIf { it.startsWith("http") },
                types = types,
                idPrefixes = prefixes,
                resources = resources,
                catalogs = catalogs,
                configurable = hints?.optBoolean("configurable") == true,
                configurationRequired = hints?.optBoolean("configurationRequired") == true,
                raw = json,
            )
        }
    }
}

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }

/** Transporte HTTP del protocolo. */
@Singleton
class StremioClient @Inject constructor(private val http: IntegrationHttp) {

    /**
     * Normaliza lo que pega el usuario: stremio://…, …/manifest.json o la URL base.
     * Devuelve la URL base sin barra final (la "transport URL" sin /manifest.json).
     */
    fun baseUrl(input: String): String {
        var u = input.trim()
        if (u.startsWith("stremio://", ignoreCase = true)) u = "https://" + u.substring("stremio://".length)
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.REJECTED, "La URL debe empezar por https://, http:// o stremio://")
        }
        u = u.substringBefore('#').trimEnd('/')
        if (u.endsWith("/manifest.json")) u = u.removeSuffix("/manifest.json")
        return u
    }

    suspend fun fetchManifest(base: String): AddonManifest =
        AddonManifest.parse(getJson(base, "$base/manifest.json").toString())

    /** Codificación compatible con encodeURIComponent (espacios como %20). */
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun resourceUrl(base: String, resource: String, type: String, id: String, extra: Map<String, String> = emptyMap()): String {
        val extraPart = extra.filterValues { it.isNotBlank() }.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        return if (extraPart.isEmpty()) "$base/$resource/$type/${enc(id)}.json"
        else "$base/$resource/$type/${enc(id)}/$extraPart.json"
    }

    /** GET con traducción de errores; addonName se usa en los mensajes. */
    suspend fun getJson(addonName: String, url: String): JSONObject {
        val resp = http.execute(ServiceId.STREMIO_ADDON, Request.Builder().url(url).header("Accept", "application/json").build())
        if (!resp.ok) {
            val kind = when (resp.code) {
                404 -> ErrorKind.NOT_FOUND
                else -> httpErrorKind(resp.code)
            }
            throw IntegrationException(ServiceId.STREMIO_ADDON, kind, "$addonName · HTTP ${resp.code}",
                retryAfterSeconds = resp.header("retry-after")?.toIntOrNull())
        }
        return runCatching { JSONObject(resp.body) }.getOrElse {
            throw IntegrationException(ServiceId.STREMIO_ADDON, ErrorKind.REJECTED, "$addonName · respuesta no es JSON válido")
        }
    }
}
