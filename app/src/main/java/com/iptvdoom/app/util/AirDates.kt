package com.iptvdoom.app.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Fechas de estreno de episodios ("2026-12-20") en texto amigable en español. */
object AirDates {
    private val es = Locale("es", "ES")
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM yyyy", es)
    private val weekday = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", es)

    fun parse(s: String?): LocalDate? = s?.trim()?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun isFuture(s: String?): Boolean = parse(s)?.isAfter(LocalDate.now()) == true

    /** "12 mar 2024". */
    fun short(s: String?): String? = parse(s)?.format(dayMonth)?.replace(".", "")

    /** "Llega hoy", "Llega mañana", "Llega el viernes 20 de diciembre (en 5 días)", o la fecha si ya salió. */
    fun arrival(s: String?): String? {
        val d = parse(s) ?: return null
        val days = ChronoUnit.DAYS.between(LocalDate.now(), d)
        return when {
            days < 0 -> "Salió el ${short(s)}"
            days == 0L -> "Llega hoy"
            days == 1L -> "Llega mañana"
            days < 60 -> "Llega el ${d.format(weekday)} (en $days días)"
            else -> "Llega el ${short(s)}"
        }
    }

    /** Estado de la serie en TMDb, en español. */
    fun status(s: String?): String? = when (s) {
        "Returning Series" -> "En emisión"
        "Ended" -> "Finalizada"
        "Canceled" -> "Cancelada"
        "In Production" -> "En producción"
        "Planned" -> "Anunciada"
        "Pilot" -> "Piloto"
        null, "" -> null
        else -> s
    }
}
