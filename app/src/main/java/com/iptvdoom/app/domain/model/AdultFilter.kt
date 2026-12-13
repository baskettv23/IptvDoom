package com.iptvdoom.app.domain.model

/**
 * Detecta categorías y canales de adultos por su nombre (lo habitual en las
 * listas IPTV: "XXX", "Adultos", "+18", "For Adults", marcas conocidas…).
 */
object AdultFilter {
    private val re = Regex(
        """(?i)(\bx{3,}\b|\badult|\badultos?\b|\+\s?18\b|\b18\s?\+|\(18\)|\bporn|\bporno|er[oó]tic|\bhentai|\bplayboy|\bbrazzers|\bhustler|\bpenthouse|\bred\s?light|\bdorcel|\bsex\b|\bsexo\b|\bsexy\b|x-rated|\bxxl tv\b|\bpassion xxx|\bvivid\b|\bbabes?\s?tv|\bjasmin|\bonlyfans|\bcamsoda|\bchaturbate|\bmilf|\bxvideos|\bpornhub)"""
    )

    fun isAdult(text: String?): Boolean = text != null && re.containsMatchIn(text)
}
