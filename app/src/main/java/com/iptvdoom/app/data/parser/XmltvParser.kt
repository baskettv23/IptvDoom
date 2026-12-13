package com.iptvdoom.app.data.parser

import android.util.Xml
import com.iptvdoom.app.data.db.entity.EpgChannelEntity
import com.iptvdoom.app.data.db.entity.EpgProgramEntity
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * Parser XMLTV por streaming (XmlPullParser). Detecta gzip por los bytes
 * mágicos, aplica un desfase opcional y descarta programas fuera de la
 * ventana útil para no llenar la base de datos.
 */
object XmltvParser {

    fun normalize(name: String): String =
        name.lowercase(Locale.ROOT)
            .replace(Regex("""\b(hd|fhd|uhd|4k|sd|hevc|h265)\b"""), "")
            .replace(Regex("[^a-z0-9]"), "")

    suspend fun parse(
        rawInput: InputStream,
        windowStart: Long,
        windowEnd: Long,
        offsetMs: Long,
        onChannels: suspend (List<EpgChannelEntity>) -> Unit,
        onPrograms: suspend (List<EpgProgramEntity>) -> Unit,
    ): Int {
        val input = BufferedInputStream(rawInput, 64 * 1024)
        input.mark(4)
        val b1 = input.read(); val b2 = input.read()
        input.reset()
        val stream: InputStream = if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(input, 64 * 1024) else input

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(stream, null)

        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val fmtNoZone = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        fun parseTime(s: String?): Long? {
            if (s.isNullOrBlank()) return null
            val t = s.trim()
            return try {
                if (t.length > 14) fmt.parse(t)?.time else fmtNoZone.parse(t.take(14))?.time
            } catch (e: Exception) {
                null
            }
        }

        val channels = ArrayList<EpgChannelEntity>(500)
        val programs = ArrayList<EpgProgramEntity>(2000)
        var total = 0

        var curChannelId: String? = null
        var curDisplay: String? = null
        var pChannel: String? = null
        var pStart: Long? = null
        var pEnd: Long? = null
        var pTitle: String? = null
        var pDesc: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "channel" -> {
                        curChannelId = parser.getAttributeValue(null, "id"); curDisplay = null
                    }
                    "display-name" -> if (curChannelId != null && curDisplay == null) {
                        curDisplay = parser.nextText()
                    }
                    "programme" -> {
                        pChannel = parser.getAttributeValue(null, "channel")
                        pStart = parseTime(parser.getAttributeValue(null, "start"))
                        pEnd = parseTime(parser.getAttributeValue(null, "stop"))
                        pTitle = null; pDesc = null
                    }
                    "title" -> if (pChannel != null && pTitle == null) pTitle = parser.nextText()
                    "desc" -> if (pChannel != null && pDesc == null) pDesc = parser.nextText()
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "channel" -> {
                        val id = curChannelId
                        if (id != null) {
                            val display = curDisplay ?: id
                            channels += EpgChannelEntity(id, display, normalize(display))
                            if (channels.size >= 500) { onChannels(ArrayList(channels)); channels.clear() }
                        }
                        curChannelId = null
                    }
                    "programme" -> {
                        val ch = pChannel; val s = pStart; val e = pEnd
                        if (ch != null && s != null && e != null) {
                            val start = s + offsetMs
                            val end = e + offsetMs
                            if (end > windowStart && start < windowEnd) {
                                programs += EpgProgramEntity(
                                    epgChannelId = ch, start = start, end = end,
                                    title = pTitle?.trim().orEmpty().ifBlank { "Sin título" },
                                    description = pDesc?.trim(),
                                )
                                total++
                                if (programs.size >= 2000) { onPrograms(ArrayList(programs)); programs.clear() }
                            }
                        }
                        pChannel = null
                    }
                }
            }
            event = parser.next()
        }
        if (channels.isNotEmpty()) onChannels(channels)
        if (programs.isNotEmpty()) onPrograms(programs)
        return total
    }
}
