package com.iptvdoom.app.domain.usecase

import com.iptvdoom.app.data.repository.PlaylistRepository
import com.iptvdoom.app.domain.integrations.MediaMetadata
import com.iptvdoom.app.domain.integrations.TrackedItem
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Episode
import com.iptvdoom.app.domain.model.PlaybackRequest
import com.iptvdoom.app.domain.model.Program
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject

/**
 * Construye las peticiones de reproducción, incluido el catch-up
 * (timeshift de programas pasados) cuando la fuente lo soporta.
 */
class BuildPlaybackRequestUseCase @Inject constructor(
    private val playlists: PlaylistRepository,
) {
    fun forChannel(c: Channel) = PlaybackRequest(
        key = c.key, title = c.name, url = c.streamUrl, logo = c.logo,
        isLive = c.type == ContentType.LIVE, userAgent = c.userAgent, referrer = c.referrer,
        playlistId = c.playlistId, group = c.group,
    )

    /** Película con ids de TMDb/IMDb para el seguimiento (si hay ficha). */
    fun forMovie(c: Channel, meta: MediaMetadata?) = forChannel(c).copy(
        tracking = meta?.takeIf { it.tmdbId != null || it.imdbId != null }
            ?.let { TrackedItem.Movie(it.tmdbId, it.imdbId, it.title) },
    )

    fun forEpisode(series: Channel, ep: Episode, showMeta: MediaMetadata? = null) = PlaybackRequest(
        key = "${series.key}:E:${ep.id}", title = "${series.name} · T${ep.season}E${ep.number}",
        url = ep.streamUrl, logo = ep.image ?: series.logo, isLive = false,
        userAgent = series.userAgent, referrer = series.referrer, playlistId = series.playlistId, group = null,
        subtitle = ep.title,
        tracking = showMeta?.takeIf { it.tmdbId != null || it.imdbId != null }
            ?.let { TrackedItem.Episode(it.tmdbId, it.imdbId, ep.season, ep.number, it.title) },
    )

    fun supportsCatchup(c: Channel) = c.catchupDays > 0 &&
        (c.streamId != null || !c.catchupSource.isNullOrBlank())

    /** Petición para ver un programa ya emitido. Null si no hay catch-up. */
    suspend fun forCatchup(c: Channel, program: Program): PlaybackRequest? {
        if (!supportsCatchup(c)) return null
        val durationMin = ((program.end - program.start) / 60_000L).toInt().coerceAtLeast(1)
        val url: String = when {
            c.streamId != null -> {
                val p = playlists.get(c.playlistId) ?: return null
                val acc = playlists.xtreamAccount(p) ?: return null
                // Formato Xtream: yyyy-MM-dd:HH-mm en la zona del servidor (se usa la local)
                val f = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US)
                acc.timeshiftUrl(c.streamId, f.format(Date(program.start)), durationMin)
            }
            else -> expandCatchupTemplate(c.catchupSource!!, c.streamUrl, program)
        }
        return PlaybackRequest(
            key = c.key + ":catchup:" + program.start, title = "${c.name} · ${program.title}",
            url = url, logo = c.logo, isLive = false, userAgent = c.userAgent,
            referrer = c.referrer, playlistId = c.playlistId, group = c.group,
            subtitle = "Catch-up",
        )
    }

    /** Sustituye los marcadores habituales de catchup-source (estilos Kodi/Flussonic). */
    private fun expandCatchupTemplate(template: String, streamUrl: String, p: Program): String {
        val startSec = p.start / 1000
        val endSec = p.end / 1000
        val utc = TimeZone.getTimeZone("UTC")
        fun fmt(pattern: String, t: Long) =
            SimpleDateFormat(pattern, Locale.US).apply { timeZone = utc }.format(Date(t))
        var out = template
            .replace("{utc}", startSec.toString())
            .replace("\${start}", startSec.toString())
            .replace("{utcend}", endSec.toString())
            .replace("\${end}", endSec.toString())
            .replace("{lutc}", (System.currentTimeMillis() / 1000).toString())
            .replace("\${now}", (System.currentTimeMillis() / 1000).toString())
            .replace("{duration}", (endSec - startSec).toString())
            .replace("\${duration}", (endSec - startSec).toString())
            .replace("{Y}", fmt("yyyy", p.start)).replace("{m}", fmt("MM", p.start))
            .replace("{d}", fmt("dd", p.start)).replace("{H}", fmt("HH", p.start))
            .replace("{M}", fmt("mm", p.start)).replace("{S}", fmt("ss", p.start))
        // Modo "append": la plantilla es solo el sufijo de la URL original
        if (!out.contains("://")) out = streamUrl + out
        return out
    }
}
