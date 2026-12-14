package com.iptvdoom.app.data.integrations.stremio

import android.util.Base64
import com.iptvdoom.app.data.integrations.SecretKeys
import com.iptvdoom.app.data.integrations.SecretStore
import com.iptvdoom.app.data.settings.AddonDebrid
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.StreamLanguage
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Genera la URL de Comet ya configurada. Comet lee su configuración (modelo
 * ConfigModel) como JSON codificado en base64 dentro de la ruta:
 *   https://comet.feels.legal/<base64(JSON)>/manifest.json
 * Formato actual de Comet: lista "debridServices" [{service, apiKey}],
 * "enableTorrent", idiomas RTN (required/allowed/exclude/preferred) y
 * "options". Si la configuración no es válida Comet usa la de por defecto
 * sin avisar, por eso se envían exactamente los campos de su web.
 * Los idiomas siguen RTN (códigos ISO de 2 letras): "la" = español latino,
 * "es" = español. Todos los campos no indicados usan los valores por defecto.
 */
@Singleton
class CometPreset @Inject constructor(
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) {
    data class Result(val url: String, val debrid: ChosenDebrid?)

    companion object {
        const val INSTANCE = "https://comet.feels.legal"
        /** Instancias anteriores que se sustituyen al reconfigurar. */
        val OLD_HOSTS = listOf("comet.elfhosted.com", "comet.feels.legal")
    }

    private val instance = INSTANCE

    /** Una configuración por cada debrid elegido. */
    suspend fun buildAll(): Pair<List<Result>, List<String>> {
        val sel = chooseDebrids(settings.current().addonDebrid, secrets)
        val list = if (sel.chosen.isEmpty()) listOf(build(null)) else sel.chosen.map { build(it) }
        return list to sel.missing
    }

    suspend fun build(chosen: ChosenDebrid?): Result {
        val s = settings.current()
        val preferred = when (s.streamLanguage) {
            StreamLanguage.LATINO -> listOf("la", "es")
            StreamLanguage.CASTELLANO -> listOf("es", "la")
            StreamLanguage.ENGLISH -> listOf("en")
            StreamLanguage.NONE -> emptyList()
        }
        val service = when (chosen?.service) {
            AddonDebrid.TORBOX -> "torbox"
            AddonDebrid.REAL_DEBRID -> "realdebrid"
            else -> "torrent"
        }
        val key = chosen?.key.orEmpty()

        val debrids = JSONArray()
        if (service != "torrent" && key.isNotBlank()) debrids.put(JSONObject().put("service", service).put("apiKey", key))
        val config = JSONObject()
            .put("maxResultsPerResolution", 0)
            // maxSize en bytes (0 = sin límite); el límite solo-4K lo afina la app
            .put("maxSize", if (s.max4kSizeGb > 0) s.max4kSizeGb.toDouble() * 1073741824.0 else 0.0)
            .put("cachedOnly", false)
            .put("sortCachedUncachedTogether", false)
            .put("removeTrash", true)
            .put("resultFormat", JSONArray(listOf("all")))
            .put("debridServices", debrids)
            // Sin debrid: torrents directos
            .put("enableTorrent", debrids.length() == 0)
            .put("deduplicateStreams", true)
            .put("scrapeDebridAccountTorrents", false)
            .put("debridStreamProxyPassword", "")
            .put(
                "languages",
                JSONObject()
                    .put("required", JSONArray())
                    .put("allowed", JSONArray())
                    .put("exclude", JSONArray())
                    // Latino primero, luego español
                    .put("preferred", JSONArray(preferred)),
            )
            .put("resolutions", JSONObject())
            .put(
                "options",
                JSONObject()
                    .put("remove_ranks_under", -10000000000.0)
                    .put("allow_english_in_languages", false)
                    // Muchos estrenos latinos no indican idioma: no se quitan
                    .put("remove_unknown_languages", false),
            )
        return Result("$instance/${encode(config.toString())}/manifest.json", chosen)
    }

    /**
     * Comet decodifica con base64 estándar y el valor va en un segmento de la
     * ruta, donde "/" o "+" romperían la URL. Para evitarlos se reescribe el
     * JSON de forma equivalente (espacios entre elementos o caracteres
     * escapados como \u00XX dentro de las cadenas) hasta que la base64 no
     * los contenga. El JSON decodificado es idéntico.
     */
    private fun encode(json: String): String {
        val safe = safeJsonForBase64(json) ?: json
        return Base64.encodeToString(safe.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    private fun b64(text: String) = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun safeJsonForBase64(json: String): String? {
        val sb = StringBuilder(json)
        repeat(400) {
            val encoded = b64(sb.toString())
            val k = encoded.indexOfFirst { it == '/' || it == '+' }
            if (k < 0) return sb.toString()
            val bp = (k / 4) * 3
            // ¿Qué posiciones están dentro de una cadena JSON?
            val inStr = BooleanArray(sb.length + 1)
            var str = false
            var esc = false
            for (i in sb.indices) {
                inStr[i] = str
                val c = sb[i]
                if (str) {
                    if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') str = false
                } else if (c == '"') str = true
            }
            var fixed = false
            for (q in listOf(bp, bp + 1, bp + 2, bp - 1, bp - 2, bp - 3).filter { it in 1 until sb.length }) {
                val c = sb[q]
                val prev = sb[q - 1]
                if (inStr[q] && c != '"' && c != '\\' && prev != '\\' && c.code < 128 && !(q >= 2 && sb[q - 2] == '\\')) {
                    sb.replace(q, q + 1, "\\u%04x".format(c.code)); fixed = true; break
                }
                if (!inStr[q] && (c in ",:{}[]\" " || prev in ",:{}[] ")) {
                    sb.insert(q, ' '); fixed = true; break
                }
            }
            if (!fixed) return null
        }
        return null
    }
}
