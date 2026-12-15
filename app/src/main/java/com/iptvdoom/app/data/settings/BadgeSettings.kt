package com.iptvdoom.app.data.settings

import org.json.JSONArray
import org.json.JSONObject

/**
 * Badges (etiquetas) de los enlaces de los addons.
 * Colores especiales: THEME_PRIMARY / THEME_SECONDARY / THEME_NEUTRAL siguen el tema de la app.
 */
const val THEME_PRIMARY = 0L
const val THEME_SECONDARY = 1L
const val THEME_NEUTRAL = 2L

enum class BadgeKind(val label: String, val sample: String, val defaultColor: Long) {
    CACHED("Listo (ya en caché)", "⚡ Listo", 0xFF4CAF50),
    LANGUAGE("Idioma preferido", "★ Latino", THEME_PRIMARY),
    RESOLUTION("Calidad", "4K", THEME_SECONDARY),
    HDR("HDR / Dolby Vision", "HDR10", 0xFFB388FF),
    SOURCE("Origen (WEB-DL, BluRay…)", "WEB-DL", THEME_NEUTRAL),
    PLATFORM("Plataforma (NF, AMZN…)", "NF", 0xFF00B0FF),
    CODEC("Códec", "HEVC", THEME_NEUTRAL),
    SIZE("Tamaño", "12.4 GB", THEME_NEUTRAL),
    SEEDERS("Seeders", "👤 120", THEME_NEUTRAL),
}

enum class BadgeStyle(val label: String) { FILLED("Relleno"), OUTLINED("Solo contorno"), TEXT("Solo texto de color") }
enum class BadgeSize(val label: String, val scale: Float) { SMALL("Pequeño", 0.85f), NORMAL("Normal", 1f), LARGE("Grande", 1.2f), XL("Muy grande (TV)", 1.4f) }
enum class BadgeShape(val label: String, val radiusDp: Int) { ROUNDED("Redondeado", 6), PILL("Píldora", 50), SQUARE("Cuadrado", 0) }

/** Colores que se pueden escoger (ARGB). */
val BADGE_PALETTE: List<Pair<Long, String>> = listOf(
    0xFFE53935 to "Rojo", 0xFFFF6D00 to "Naranja", 0xFFFFD600 to "Amarillo", 0xFF4CAF50 to "Verde",
    0xFF1DE9B6 to "Turquesa", 0xFF00B0FF to "Celeste", 0xFF2962FF to "Azul", 0xFFB388FF to "Lila",
    0xFFAA00FF to "Morado", 0xFFFF4081 to "Rosa", 0xFFFFFFFF to "Blanco", 0xFF9E9E9E to "Gris claro", 0xFF424242 to "Gris oscuro",
)

data class BadgeSettings(
    val hidden: Set<BadgeKind> = emptySet(),
    val colors: Map<BadgeKind, Long> = emptyMap(),
    val style: BadgeStyle = BadgeStyle.FILLED,
    val size: BadgeSize = BadgeSize.NORMAL,
    val shape: BadgeShape = BadgeShape.ROUNDED,
    /** Línea de audio debajo de los badges (🔊 idiomas · formato · canales). */
    val showAudio: Boolean = true,
) {
    fun visible(k: BadgeKind) = k !in hidden
    fun colorOf(k: BadgeKind) = colors[k] ?: k.defaultColor

    fun colorName(k: BadgeKind): String {
        val c = colorOf(k)
        return when (c) {
            THEME_PRIMARY -> "Color principal del tema"
            THEME_SECONDARY -> "Color secundario del tema"
            THEME_NEUTRAL -> "Gris del tema"
            else -> BADGE_PALETTE.firstOrNull { it.first == c }?.second ?: "Personalizado"
        }
    }

    fun toJson(): String = JSONObject().apply {
        put("hidden", JSONArray(hidden.map { it.name }))
        put("colors", JSONObject().apply { colors.forEach { (k, v) -> put(k.name, v) } })
        put("style", style.name); put("size", size.name); put("shape", shape.name); put("audio", showAudio)
    }.toString()

    companion object {
        fun fromJson(s: String?): BadgeSettings {
            if (s.isNullOrBlank()) return BadgeSettings()
            return runCatching {
                val o = JSONObject(s)
                val hid = o.optJSONArray("hidden")
                val col = o.optJSONObject("colors")
                BadgeSettings(
                    hidden = buildSet { if (hid != null) for (i in 0 until hid.length()) runCatching { add(BadgeKind.valueOf(hid.getString(i))) } },
                    colors = buildMap { col?.keys()?.forEach { k -> runCatching { put(BadgeKind.valueOf(k), col.getLong(k)) } } },
                    style = runCatching { BadgeStyle.valueOf(o.optString("style")) }.getOrDefault(BadgeStyle.FILLED),
                    size = runCatching { BadgeSize.valueOf(o.optString("size")) }.getOrDefault(BadgeSize.NORMAL),
                    shape = runCatching { BadgeShape.valueOf(o.optString("shape")) }.getOrDefault(BadgeShape.ROUNDED),
                    showAudio = o.optBoolean("audio", true),
                )
            }.getOrDefault(BadgeSettings())
        }
    }
}
