package com.iptvdoom.app.data.remote

import android.util.JsonReader
import android.util.JsonToken
import com.iptvdoom.app.domain.model.Episode
import com.iptvdoom.app.util.AppException
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Credenciales y URL base normalizada de un servidor Xtream Codes. */
data class XtreamAccount(val server: String, val username: String, val password: String) {
    /** URL base sin barra final y con esquema. */
    val base: String = server.trim().trimEnd('/').let {
        if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun api(action: String? = null, extra: String = ""): String =
        "$base/player_api.php?username=${enc(username)}&password=${enc(password)}" +
            (action?.let { "&action=$it" } ?: "") + extra

    fun liveUrl(id: Long, ext: String) = "$base/live/$username/$password/$id.$ext"
    fun movieUrl(id: Long, ext: String) = "$base/movie/$username/$password/$id.$ext"
    fun seriesUrl(id: String, ext: String) = "$base/series/$username/$password/$id.$ext"
    fun epgUrl() = "$base/xmltv.php?username=${enc(username)}&password=${enc(password)}"

    /** URL de catch-up/timeshift del estándar Xtream. */
    fun timeshiftUrl(streamId: Long, startFormatted: String, durationMin: Int) =
        "$base/timeshift/$username/$password/$durationMin/$startFormatted/$streamId.ts"
}

/**
 * Cliente de la API Xtream (player_api.php). Las listas grandes se leen
 * con JsonReader en streaming para no agotar memoria en TV de gama baja.
 */
@Singleton
class XtreamApi @Inject constructor(private val http: HttpSource) {

    /** Valida la cuenta y devuelve la fecha de expiración (o null). */
    suspend fun authenticate(acc: XtreamAccount, userAgent: String?): Long? {
        val text = http.getText(acc.api(), userAgent)
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw AppException("El servidor no respondió como Xtream Codes. Revisa la URL.")
        }
        val info = json.optJSONObject("user_info")
            ?: throw AppException("Respuesta Xtream sin datos de usuario.")
        if (info.optString("auth") != "1" && info.optInt("auth", 0) != 1) {
            throw AppException("Usuario o contraseña incorrectos.")
        }
        val status = info.optString("status")
        if (status.isNotEmpty() && !status.equals("Active", ignoreCase = true)) {
            throw AppException("La cuenta no está activa (estado: $status).")
        }
        return info.optString("exp_date").toLongOrNull()?.times(1000)
    }

    /** Mapa id → nombre de categoría. */
    suspend fun categories(acc: XtreamAccount, action: String, userAgent: String?): Map<String, String> {
        val text = http.getText(acc.api(action), userAgent)
        val arr = try { JSONArray(text) } catch (e: Exception) { JSONArray() }
        val map = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            map[o.optString("category_id")] = o.optString("category_name")
        }
        return map
    }

    /**
     * Recorre un array JSON grande de objetos planos. Cada objeto llega como
     * mapa de cadenas (los valores anidados se ignoran).
     */
    suspend fun streamArray(
        acc: XtreamAccount, action: String, userAgent: String?,
        onItem: suspend (Map<String, String>) -> Unit,
    ) {
        http.open(acc.api(action), userAgent) { input -> readFlatArray(input, onItem) }
    }

    private suspend fun readFlatArray(input: InputStream, onItem: suspend (Map<String, String>) -> Unit) {
        val reader = JsonReader(InputStreamReader(input, Charsets.UTF_8))
        reader.isLenient = true
        if (reader.peek() != JsonToken.BEGIN_ARRAY) return // p. ej. {} cuando no hay datos
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue }
            val map = HashMap<String, String>(24)
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                when (reader.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> map[name] = reader.nextString()
                    JsonToken.BOOLEAN -> map[name] = reader.nextBoolean().toString()
                    JsonToken.NULL -> reader.nextNull()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            onItem(map)
        }
        reader.endArray()
    }

    /** Episodios de una serie, ordenados por temporada y número. */
    suspend fun seriesEpisodes(acc: XtreamAccount, seriesId: Long, userAgent: String?): List<Episode> {
        val text = http.getText(acc.api("get_series_info", "&series_id=$seriesId"), userAgent)
        val json = try { JSONObject(text) } catch (e: Exception) {
            throw AppException("No se pudo leer la información de la serie.")
        }
        val result = ArrayList<Episode>()
        val episodes = json.opt("episodes")
        fun addFrom(arr: JSONArray, seasonKey: Int) {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val id = e.optString("id")
                val ext = e.optString("container_extension").ifBlank { "mp4" }
                val info = e.optJSONObject("info")
                result += Episode(
                    id = id,
                    season = e.optInt("season", seasonKey),
                    number = e.optInt("episode_num", i + 1),
                    title = e.optString("title").ifBlank { "Episodio ${i + 1}" },
                    streamUrl = acc.seriesUrl(id, ext),
                    image = info?.optString("movie_image")?.takeIf { it.isNotBlank() },
                    plot = info?.optString("plot")?.takeIf { it.isNotBlank() },
                    durationSecs = info?.optLong("duration_secs")?.takeIf { it > 0 },
                    airDate = (info?.optString("air_date")?.takeIf { it.isNotBlank() }
                        ?: info?.optString("releasedate")?.takeIf { it.isNotBlank() })?.take(10),
                )
            }
        }
        when (episodes) {
            is JSONObject -> episodes.keys().forEach { k ->
                episodes.optJSONArray(k)?.let { addFrom(it, k.toIntOrNull() ?: 1) }
            }
            is JSONArray -> for (i in 0 until episodes.length()) {
                episodes.optJSONArray(i)?.let { addFrom(it, i + 1) }
            }
        }
        return result.sortedWith(compareBy({ it.season }, { it.number }))
    }
}
