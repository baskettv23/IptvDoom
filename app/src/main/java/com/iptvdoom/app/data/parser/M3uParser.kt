package com.iptvdoom.app.data.parser

import com.iptvdoom.app.domain.model.ContentType
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/** Entrada leída de un M3U, antes de convertirse en entidad. */
data class M3uEntry(
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val tvgId: String?,
    val tvgName: String?,
    val country: String?,
    val language: String?,
    val type: ContentType,
    val catchupDays: Int,
    val catchupSource: String?,
    val userAgent: String?,
    val referrer: String?,
)

/**
 * Lector de M3U/M3U8 por streaming: no carga el archivo completo en memoria,
 * así soporta listas de cientos de miles de entradas.
 * Entrega las entradas por lotes a [onBatch] y devuelve la URL de EPG de la
 * cabecera (#EXTM3U url-tvg / x-tvg-url) si existe.
 */
object M3uParser {
    private val attrRegex = Regex("""([\w-]+)\s*=\s*"([^"]*)"""")
    private val videoExt = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "m4v", "webm", "mpg", "mpeg")

    suspend fun parse(
        input: InputStream,
        batchSize: Int = 1000,
        onBatch: suspend (List<M3uEntry>) -> Unit,
    ): String? {
        var epgUrl: String? = null
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 64 * 1024)
        val batch = ArrayList<M3uEntry>(batchSize)

        // Estado de la entrada en curso
        var attrs: Map<String, String> = emptyMap()
        var title: String? = null
        var extGroup: String? = null
        var ua: String? = null
        var ref: String? = null
        var firstLine = true

        reader.useLines { lines ->
            for (raw in lines) {
                var line = raw.trim()
                if (firstLine) {
                    line = line.removePrefix("﻿") // BOM
                    firstLine = false
                }
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        val h = parseAttrs(line)
                        epgUrl = h["url-tvg"] ?: h["x-tvg-url"] ?: epgUrl
                        // Algunas listas ponen varias EPG separadas por coma
                        epgUrl = epgUrl?.split(',')?.firstOrNull()?.trim()
                    }
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        attrs = parseAttrs(line)
                        title = extractTitle(line)
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) ->
                        extGroup = line.substringAfter(':').trim()
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val opt = line.substringAfter(':')
                        when {
                            opt.startsWith("http-user-agent=", true) -> ua = opt.substringAfter('=')
                            opt.startsWith("http-referrer=", true) -> ref = opt.substringAfter('=')
                            opt.startsWith("http-referer=", true) -> ref = opt.substringAfter('=')
                        }
                    }
                    line.startsWith("#") -> Unit // Otras directivas: se ignoran
                    else -> {
                        // Línea de URL: cierra la entrada
                        val url = line
                        if (url.contains("://")) {
                            val name = title?.takeIf { it.isNotBlank() }
                                ?: attrs["tvg-name"] ?: url.substringAfterLast('/')
                            batch += M3uEntry(
                                name = name,
                                url = url,
                                logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() },
                                group = (attrs["group-title"] ?: extGroup)
                                    ?.takeIf { it.isNotBlank() } ?: "Sin categoría",
                                tvgId = attrs["tvg-id"]?.takeIf { it.isNotBlank() },
                                tvgName = attrs["tvg-name"]?.takeIf { it.isNotBlank() },
                                country = attrs["tvg-country"]?.takeIf { it.isNotBlank() }?.uppercase(),
                                language = attrs["tvg-language"]?.takeIf { it.isNotBlank() },
                                type = detectType(url, attrs),
                                catchupDays = (attrs["catchup-days"] ?: attrs["tvg-rec"])?.toIntOrNull() ?: 0,
                                catchupSource = attrs["catchup-source"]?.takeIf { it.isNotBlank() },
                                userAgent = ua ?: attrs["user-agent"],
                                referrer = ref ?: attrs["referrer"],
                            )
                            if (batch.size >= batchSize) {
                                onBatch(ArrayList(batch))
                                batch.clear()
                            }
                        }
                        attrs = emptyMap(); title = null; extGroup = null; ua = null; ref = null
                    }
                }
            }
        }
        if (batch.isNotEmpty()) onBatch(batch)
        return epgUrl
    }

    private fun parseAttrs(line: String): Map<String, String> =
        attrRegex.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    /**
     * El título va tras la primera coma fuera de comillas (después de los
     * atributos); así se conservan títulos con comas como "Canal A, HD".
     */
    private fun extractTitle(line: String): String {
        var inQuotes = false
        line.forEachIndexed { i, c ->
            if (c == '"') inQuotes = !inQuotes
            else if (c == ',' && !inQuotes) return line.substring(i + 1).trim()
        }
        return ""
    }

    private fun detectType(url: String, attrs: Map<String, String>): ContentType {
        val lower = url.lowercase()
        attrs["type"]?.lowercase()?.let {
            if (it.contains("movie") || it.contains("vod")) return ContentType.MOVIE
            if (it.contains("series")) return ContentType.SERIES
        }
        if (lower.contains("/movie/")) return ContentType.MOVIE
        if (lower.contains("/series/")) return ContentType.SERIES
        val ext = lower.substringBefore('?').substringAfterLast('.', "")
        return if (ext in videoExt) ContentType.MOVIE else ContentType.LIVE
    }
}
