package com.iptvdoom.app.domain.usecase

import android.net.Uri
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Episode

/**
 * Listas M3U que traen cada episodio como una entrada suelta
 * ("Serie LAT S01 E03", "Serie 1x03", "Serie Temporada 1 Capítulo 3"):
 * se agrupan en una sola serie con sus temporadas y episodios.
 */
object M3uSeries {
    private const val PREFIX = "m3useries:"

    data class Parsed(val show: String, val season: Int, val episode: Int)

    private val patterns = listOf(
        // S01 E03, S01E03, T01E03, S1.E3, S01 EP03
        Regex("""^(.*?)[\s._\-:|]*\b[ST](\d{1,2})[\s._\-]*E[Pp]?\s*(\d{1,4})\b.*$""", RegexOption.IGNORE_CASE),
        // 1x03
        Regex("""^(.*?)[\s._\-:|]+(\d{1,2})x(\d{1,3})\b.*$""", RegexOption.IGNORE_CASE),
        // Temporada 1 Capítulo 3 / Episodio 3
        Regex("""^(.*?)[\s._\-:|]*Temporada\s*(\d{1,2})\s*[\-,:.]?\s*(?:Cap[ií]tulo|Episodio|Ep\.?)\s*(\d{1,4}).*$""", RegexOption.IGNORE_CASE),
        // Capítulo 3 / Episodio 3 sin temporada (telenovelas): temporada 1
        Regex("""^(.*?)[\s._\-:|]*(?:Cap[ií]tulo|Episodio|Cap\.|Ep\.)\s*(\d{1,4})\b.*$""", RegexOption.IGNORE_CASE),
    )

    fun parse(name: String): Parsed? {
        for ((i, r) in patterns.withIndex()) {
            val m = r.matchEntire(name.trim()) ?: continue
            val show = m.groupValues[1].trim().trimEnd('-', ':', '|', '.', '_', ' ', '(').trim()
            if (show.length < 2) continue
            return if (i == 3) Parsed(show, 1, m.groupValues[2].toIntOrNull() ?: continue)
            else Parsed(show, m.groupValues[2].toIntOrNull() ?: continue, m.groupValues[3].toIntOrNull() ?: continue)
        }
        return null
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()

    fun isGroupKey(key: String) = key.startsWith(PREFIX)

    fun groupKey(playlistId: Long, show: String) = "$PREFIX$playlistId:${Uri.encode(show)}"

    /** (playlistId, nombre de la serie) de una clave de grupo. */
    fun fromKey(key: String): Pair<Long, String>? {
        val rest = key.removePrefix(PREFIX)
        val pid = rest.substringBefore(':').toLongOrNull() ?: return null
        return pid to Uri.decode(rest.substringAfter(':'))
    }

    /**
     * Junta los episodios sueltos en una entrada por serie (en el orden en
     * que aparece la serie). Lo que no parece episodio se deja igual.
     */
    fun group(list: List<Channel>): List<Channel> {
        val out = ArrayList<Channel>(list.size / 4 + 8)
        val index = HashMap<String, Int>()
        val counts = HashMap<String, Int>()
        for (c in list) {
            if (c.seriesId != null || c.type != ContentType.SERIES) { out += c; continue }
            val p = parse(c.name)
            if (p == null) { out += c; continue }
            val k = norm(p.show)
            counts[k] = (counts[k] ?: 0) + 1
            if (k !in index) {
                index[k] = out.size
                out += c.copy(key = groupKey(c.playlistId, p.show), name = p.show, streamUrl = "")
            } else if (out[index[k]!!].logo == null && c.logo != null) {
                out[index[k]!!] = out[index[k]!!].copy(logo = c.logo)
            }
        }
        // Número de episodios en la sinopsis corta de la tarjeta
        return out.map { ch ->
            if (!isGroupKey(ch.key)) ch
            else ch.copy(plot = "${counts[norm(ch.name)] ?: 0} episodios")
        }
    }

    /** Episodios (ordenados) de una serie agrupada, a partir de las entradas de la lista. */
    fun episodesOf(show: String, entries: List<Channel>): List<Episode> {
        val k = norm(show)
        return entries.mapNotNull { c ->
            val p = parse(c.name) ?: return@mapNotNull null
            if (norm(p.show) != k) return@mapNotNull null
            Episode(
                id = c.key, season = p.season, number = p.episode,
                title = c.name.substringAfter(p.show).trim().trimStart('-', ':', '|', ' ').ifBlank { c.name },
                streamUrl = c.streamUrl, image = c.logo, plot = c.plot, durationSecs = null,
            )
        }.distinctBy { it.season to it.number }.sortedWith(compareBy({ it.season }, { it.number }))
    }
}
