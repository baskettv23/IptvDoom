package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.StreamLanguage
import com.iptvdoom.app.domain.integrations.StreamOption
import javax.inject.Inject
import javax.inject.Singleton

/** Datos que se leen del texto del stream (los addons los ponen en título/descripción). */
data class StreamInfo(
    val language: StreamLanguage?,
    val is4k: Boolean,
    val resolution: String?,
    val sizeGb: Double?,
)

data class RankedStream(val option: StreamOption, val info: StreamInfo, val preferred: Boolean)

data class RankedStreams(val streams: List<RankedStream>, val hiddenOversized: Int)

/**
 * Ordena y filtra los streams de cualquier addon según las preferencias:
 * primero el idioma elegido (Latino por defecto) y fuera los 4K que pasen
 * del tamaño máximo (20 GB por defecto). Funciona aunque el addon no se
 * haya configurado, porque se basa en lo que el addon muestra en el texto.
 */
@Singleton
class StreamRanker @Inject constructor(private val settings: SettingsRepository) {

    private val sizeRegex = Regex("""(\d+(?:[.,]\d+)?)\s*(GB|GiB|MB|MiB|TB)\b""", RegexOption.IGNORE_CASE)
    private val latino = Regex(
        """(?i)\b(latino|latin[oa]?\s*americano|lat|latam|es[-_]?mx|es[-_]?la|spa[-_]?lat|castellano\s*latino)\b|🇲🇽|🇦🇷|🇨🇴"""
    )
    private val castellano = Regex("""(?i)\b(castellano|castilian|es[-_]?es|spain)\b|🇪🇸""")
    private val spanishGeneric = Regex("""(?i)\b(spanish|español|espanol|spa|esp)\b""")
    private val english = Regex("""(?i)\b(english|eng)\b|🇬🇧|🇺🇸""")
    private val res4k = Regex("""(?i)\b(2160p|4k|uhd)\b""")
    private val resOther = Regex("""(?i)\b(1080p|720p|480p)\b""")

    fun parse(o: StreamOption): StreamInfo {
        val text = listOfNotNull(o.title, o.description, o.filename).joinToString(" ")
        val lang = when {
            latino.containsMatchIn(text) -> StreamLanguage.LATINO
            castellano.containsMatchIn(text) -> StreamLanguage.CASTELLANO
            // "Spanish" sin más: en la práctica suele ser latino o dual; se trata como latino débil
            spanishGeneric.containsMatchIn(text) -> StreamLanguage.LATINO
            english.containsMatchIn(text) -> StreamLanguage.ENGLISH
            else -> null
        }
        val size = sizeRegex.findAll(text).lastOrNull()?.let { m ->
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
            when (m.groupValues[2].uppercase()) {
                "MB", "MIB" -> n / 1024.0
                "TB" -> n * 1024.0
                else -> n
            }
        }
        val is4k = res4k.containsMatchIn(text)
        return StreamInfo(lang, is4k, if (is4k) "4K" else resOther.find(text)?.value?.lowercase(), size)
    }

    suspend fun rank(options: List<StreamOption>): RankedStreams {
        val s = settings.current()
        var hidden = 0
        val ranked = options.mapNotNull { o ->
            val info = parse(o)
            val oversized = s.max4kSizeGb > 0 && info.is4k && (info.sizeGb ?: 0.0) > s.max4kSizeGb
            if (oversized && s.hideOversized) { hidden++; return@mapNotNull null }
            val preferred = s.streamLanguage != StreamLanguage.NONE && info.language == s.streamLanguage
            RankedStream(o, info, preferred) to oversized
        }
            // Orden estable: idioma preferido primero, los que se pasan de tamaño al final
            .sortedWith(compareBy({ !it.first.preferred }, { it.second }))
            .map { it.first }
        return RankedStreams(ranked, hidden)
    }
}
