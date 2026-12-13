package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.data.settings.StreamLanguage
import com.iptvdoom.app.domain.integrations.StreamOption
import javax.inject.Inject
import javax.inject.Singleton

data class RankedStream(
    val option: StreamOption,
    /** Información técnica leída del texto (idiomas, audio, origen, plataforma…). */
    val info: ParsedStream,
    /** Idioma principal según la preferencia (para ordenar). */
    val language: StreamLanguage?,
    val preferred: Boolean,
)

data class RankedStreams(val streams: List<RankedStream>, val hiddenOversized: Int)

/**
 * Ordena y filtra los streams de cualquier addon según las preferencias:
 * primero el idioma elegido (Latino por defecto) y fuera los 4K que pasen
 * del tamaño máximo (20 GB por defecto). Funciona aunque el addon no se
 * haya configurado, porque se basa en lo que el addon muestra en el texto.
 */
@Singleton
class StreamRanker @Inject constructor(private val settings: SettingsRepository) {

    private fun languageOf(p: ParsedStream, pref: StreamLanguage): StreamLanguage? {
        val map = mapOf("Latino" to StreamLanguage.LATINO, "Castellano" to StreamLanguage.CASTELLANO, "Inglés" to StreamLanguage.ENGLISH)
        val found = p.languages.mapNotNull { map[it] }
        // Si el stream trae el idioma preferido entre varios, cuenta como preferido
        return if (pref in found) pref else found.firstOrNull()
    }

    suspend fun rank(options: List<StreamOption>): RankedStreams {
        val s = settings.current()
        var hidden = 0
        val ranked = options.mapNotNull { o ->
            val info = StreamParser.parse(o.title, o.description, o.filename)
            val is4k = info.resolution == "4K"
            val oversized = s.max4kSizeGb > 0 && is4k && (info.sizeGb ?: 0.0) > s.max4kSizeGb
            if (oversized && s.hideOversized) { hidden++; return@mapNotNull null }
            val lang = languageOf(info, s.streamLanguage)
            val preferred = s.streamLanguage != StreamLanguage.NONE && lang == s.streamLanguage
            RankedStream(o, info, lang, preferred) to oversized
        }
            // Orden estable: idioma preferido primero, los que se pasan de tamaño al final
            .sortedWith(compareBy({ !it.first.preferred }, { it.second }))
            .map { it.first }
        return RankedStreams(ranked, hidden)
    }
}
