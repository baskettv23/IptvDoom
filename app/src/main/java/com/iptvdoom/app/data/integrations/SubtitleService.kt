package com.iptvdoom.app.data.integrations

import com.iptvdoom.app.data.integrations.tmdb.TmdbProvider
import com.iptvdoom.app.domain.integrations.TrackedItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Subtítulos en español por internet, desde el addon público de
 * OpenSubtitles para Stremio (no necesita clave). Busca por IMDb; si solo
 * hay id de TMDb, lo traduce con TMDb.
 */
@Singleton
class SubtitleService @Inject constructor(
    client: OkHttpClient,
    private val tmdb: TmdbProvider,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    private val http = client.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    private val base = "https://opensubtitles-v3.strem.io"

    /** URL del mejor subtítulo en español, o null si no hay. */
    suspend fun spanish(item: TrackedItem): String? = withContext(Dispatchers.IO) {
        runCatching {
            val (type, id) = when (item) {
                is TrackedItem.Movie -> "movie" to (item.imdbId ?: imdbFor("movie", item.tmdbId) ?: return@runCatching null)
                is TrackedItem.Episode -> {
                    val imdb = item.showImdbId ?: imdbFor("tv", item.showTmdbId) ?: return@runCatching null
                    "series" to "$imdb:${item.season}:${item.number}"
                }
            }
            val req = Request.Builder().url("$base/subtitles/$type/$id.json").build()
            val body = http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return@runCatching null
            val subs = JSONObject(body).optJSONArray("subtitles") ?: return@runCatching null
            val all = (0 until subs.length()).mapNotNull { subs.optJSONObject(it) }
            // Español (spa/spl/es); se prefiere latino si viene marcado
            val es = all.filter { it.optString("lang").lowercase() in setOf("spa", "spl", "es", "es-mx", "es-419", "ea") }
            val pick = es.firstOrNull { it.optString("lang").lowercase() in setOf("spl", "es-mx", "es-419", "ea") } ?: es.firstOrNull()
            val url = pick?.optString("url")?.takeIf { it.startsWith("http") } ?: return@runCatching null
            download(url)
        }.getOrNull()
    }

    /**
     * Baja el subtítulo y lo deja como archivo .srt en UTF-8. Si lo que llega
     * no es un SRT válido se descarta: un subtítulo roto hacía fallar todo
     * el vídeo ("formato no compatible").
     */
    private fun download(url: String): String? {
        val bytes = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body?.bytes()
        } ?: return null
        if (bytes.size < 50 || bytes.size > 3_000_000) return null
        // UTF-8 si es válido; si no, Windows-1252 (lo normal en subtítulos en español)
        val text = runCatching {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrElse { String(bytes, charset("windows-1252")) }
            .removePrefix("\uFEFF").replace("\r\n", "\n")
        if (!text.contains("-->")) return null
        val dir = java.io.File(context.cacheDir, "subs").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7 * 86_400_000L }?.forEach { it.delete() }
        val f = java.io.File(dir, "s${url.hashCode().toUInt()}.srt")
        f.writeText(text)
        return android.net.Uri.fromFile(f).toString()
    }

    private suspend fun imdbFor(kind: String, tmdbId: Int?): String? {
        if (tmdbId == null || !tmdb.isConfigured()) return null
        return runCatching { tmdb.request("/$kind/$tmdbId/external_ids", emptyMap()) }.getOrNull()
            ?.optString("imdb_id")?.takeIf { it.startsWith("tt") }
    }
}
