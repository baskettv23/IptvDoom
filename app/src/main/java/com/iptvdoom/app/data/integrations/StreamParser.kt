package com.iptvdoom.app.data.integrations

/** Todo lo que se puede leer del texto de un stream (título, descripción, archivo). */
data class ParsedStream(
    /** "4K", "1080p", "720p"… */
    val resolution: String?,
    /** Idiomas de audio detectados, en orden: "Latino", "Castellano", "Inglés"… */
    val languages: List<String>,
    /** "Atmos", "TrueHD", "DTS-HD MA", "DD+", "AAC"… */
    val audio: List<String>,
    /** "7.1", "5.1", "2.0" */
    val channels: String?,
    /** "REMUX", "BluRay", "WEB-DL", "WEBRip", "HDTV"… */
    val source: String?,
    /** "Netflix", "Amazon", "Disney+", "Max"… */
    val platform: String?,
    /** "Dolby Vision", "HDR10+", "HDR10", "HDR" */
    val hdr: List<String>,
    /** "HEVC", "H.264", "AV1" */
    val codec: String?,
    val sizeGb: Double?,
    val seeders: Int?,
    /** true = listo al instante en el debrid ([TB+], [RD+], ⚡) */
    val cached: Boolean,
    /** Audio dual o multi-idioma */
    val multiAudio: Boolean,
)

/**
 * Lee la información técnica que los addons (Torrentio, Comet…) y los
 * plugins ponen en el texto del stream. Es puro Kotlin (sin Android) para
 * poder probarlo aparte.
 */
object StreamParser {
    private fun r(p: String, ci: Boolean = true) = if (ci) Regex(p, RegexOption.IGNORE_CASE) else Regex(p)

    private val sizeRegex = r("""(\d+(?:[.,]\d+)?)\s*(GB|GiB|MB|MiB|TB)\b""")
    private val seedersRegex = r("""👤\s*(\d+)""")

    private val resolutions = listOf(
        "4K" to r("""\b(2160p|4k|uhd)\b"""),
        "1440p" to r("""\b1440p\b"""),
        "1080p" to r("""\b(1080p|1080i|fhd)\b"""),
        "720p" to r("""\b720p\b"""),
        "480p" to r("""\b(480p|576p|sd)\b"""),
    )

    // Idiomas: palabra o bandera. "Latino" antes que "Castellano" para no confundir.
    private val languages = listOf(
        "Latino" to r("""\b(latino|latin[oa]?\s*americano|lat|latam|es[-_]?mx|es[-_]?419|spa[-_]?lat)\b|🇲🇽|🇦🇷|🇨🇴|🇨🇱|🇵🇪"""),
        "Castellano" to r("""\b(castellano|castilian|es[-_]?es|spain|esp)\b|🇪🇸"""),
        "Inglés" to r("""\b(english|eng|ingl[eé]s)\b|🇬🇧|🇺🇸"""),
        "Portugués" to r("""\b(portugu[eé]se?|por|dublado|pt[-_]?br)\b|🇧🇷|🇵🇹"""),
        "Francés" to r("""\b(french|fran[cç]ais|vff|vf2?|truefrench)\b|🇫🇷"""),
        "Italiano" to r("""\b(italian|ita)\b|🇮🇹"""),
        "Alemán" to r("""\b(german|deutsch|ger)\b|🇩🇪"""),
        "Japonés" to r("""\b(japanese|jap|jpn)\b|🇯🇵"""),
        "Coreano" to r("""\b(korean|kor)\b|🇰🇷"""),
        "Ruso" to r("""\b(russian|rus)\b|🇷🇺"""),
        "Hindi" to r("""\b(hindi)\b|🇮🇳"""),
    )
    // "Spanish/Español" sin más: se cuenta como Latino si no hay otro español
    private val spanishGeneric = r("""\b(spanish|español|espanol|spa)\b""")
    private val multi = r("""\b(dual(\s*audio)?|multi(\s*audio)?|multilang|dual[-_.]?lat)\b""")

    private val audios = listOf(
        "Atmos" to r("""\batmos\b"""),
        "TrueHD" to r("""\btrue[-_. ]?hd\b"""),
        "DTS-HD MA" to r("""\bdts[-_. ]?hd[-_. ]?ma\b"""),
        "DTS:X" to r("""\bdts[-_. ]?x\b"""),
        "DTS" to r("""\bdts\b"""),
        // Los códecs suelen ir pegados a los canales: DDP5.1, AAC2.0, DD5.1
        "DD+" to r("""\b(ddp|dd\+|e[-_. ]?ac[-_. ]?3|eac3)(?=\d|\b|\s|$)"""),
        "DD" to r("""\b(dd|ac3|dolby\s*digital)(?=\d|\b)"""),
        "AAC" to r("""\baac(?=\d|\b)"""),
        "FLAC" to r("""\bflac\b"""),
        "Opus" to r("""\bopus\b"""),
        "MP3" to r("""\bmp3\b"""),
    )
    private val channelsRegex = r("""(?<!\d)(?<!\d\.)([257]\.[01])(?!\d)""")

    private val sources = listOf(
        "REMUX" to r("""\bremux\b"""),
        "BluRay" to r("""\b(blu[-_. ]?ray|bdrip|brrip|bdremux|bd)\b"""),
        "WEB-DL" to r("""\bweb[-_. ]?dl\b"""),
        "WEBRip" to r("""\bweb[-_. ]?rip\b"""),
        "WEB" to r("""\bweb\b"""),
        "HDTV" to r("""\bhdtv\b"""),
        "DVDRip" to r("""\b(dvdrip|dvd)\b"""),
        "HDRip" to r("""\bhdrip\b"""),
        "CAM" to r("""\b(cam|camrip|hdcam|ts|telesync|hdts)\b"""),
    )

    // Plataformas: códigos de escena en mayúsculas (sensibles a mayúsculas) o nombre completo
    private val platforms = listOf(
        "Netflix" to Regex("""\bNF\b|(?i)\bnetflix\b"""),
        "Amazon" to Regex("""\bAMZN\b|(?i)\b(amazon|prime\s*video)\b"""),
        "Disney+" to Regex("""\bDSNP\b|(?i)\bdisney\+?\b"""),
        "Max" to Regex("""\b(HMAX|MAX)\b|(?i)\bhbo\s*max\b"""),
        "Apple TV+" to Regex("""\b(ATVP|APTV)\b|(?i)\bapple\s*tv\+?\b"""),
        "Hulu" to Regex("""\bHULU\b|(?i)\bhulu\b"""),
        "Peacock" to Regex("""\bPCOK\b|(?i)\bpeacock\b"""),
        "Paramount+" to Regex("""\bPMTP\b|(?i)\bparamount\+?\b"""),
        "Crunchyroll" to Regex("""\bCR\b|(?i)\bcrunchyroll\b"""),
        "iTunes" to Regex("""\biT\b|(?i)\bitunes\b"""),
        "Star+" to Regex("""\bSTAR\+|(?i)\bstar\s*plus\b"""),
        "Vix" to Regex("""(?i)\bvix\b"""),
    )

    private val hdrs = listOf(
        "Dolby Vision" to r("""\b(dv|dovi|dolby[-_. ]?vision)\b"""),
        "HDR10+" to r("""\bhdr10(\+|plus)"""),
        "HDR10" to r("""\bhdr10\b"""),
        "HDR" to r("""\bhdr\b"""),
        "HLG" to r("""\bhlg\b"""),
    )

    private val codecs = listOf(
        "HEVC" to r("""\b(hevc|x265|h[.]?265)\b"""),
        "AV1" to r("""\bav1\b"""),
        "H.264" to r("""\b(x264|h[.]?264|avc)\b"""),
    )

    private val cachedRegex = Regex("""\[(TB|RD|AD|PM|DL|ED|OC)\+]|⚡""")

    fun parse(vararg parts: String?): ParsedStream {
        val text = parts.filterNotNull().joinToString(" \n ")

        val langs = languages.filter { it.second.containsMatchIn(text) }.map { it.first }.toMutableList()
        if ("Latino" !in langs && "Castellano" !in langs && spanishGeneric.containsMatchIn(text)) langs.add(0, "Latino")

        val audio = audios.filter { it.second.containsMatchIn(text) }.map { it.first }
            // "DTS" sobra si ya hay una variante concreta; "DD" si ya hay "DD+"
            .let { a -> a.filterNot { (it == "DTS" && a.any { x -> x.startsWith("DTS") && x != "DTS" }) || (it == "DD" && "DD+" in a) } }

        val hdr = hdrs.filter { it.second.containsMatchIn(text) }.map { it.first }
            .let { h -> h.filterNot { (it == "HDR" && h.any { x -> x.startsWith("HDR1") }) || (it == "HDR10" && "HDR10+" in h) } }

        val size = sizeRegex.findAll(text).lastOrNull()?.let { m ->
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
            when (m.groupValues[2].uppercase()) {
                "MB", "MIB" -> n / 1024.0
                "TB" -> n * 1024.0
                else -> n
            }
        }

        return ParsedStream(
            resolution = resolutions.firstOrNull { it.second.containsMatchIn(text) }?.first,
            languages = langs,
            audio = audio,
            channels = channelsRegex.find(text)?.groupValues?.get(1),
            source = sources.firstOrNull { it.second.containsMatchIn(text) }?.first,
            platform = platforms.firstOrNull { it.second.containsMatchIn(text) }?.first,
            hdr = hdr,
            codec = codecs.firstOrNull { it.second.containsMatchIn(text) }?.first,
            sizeGb = size,
            seeders = seedersRegex.find(text)?.groupValues?.get(1)?.toIntOrNull(),
            cached = cachedRegex.containsMatchIn(text),
            multiAudio = langs.size > 1 || multi.containsMatchIn(text),
        )
    }
}
