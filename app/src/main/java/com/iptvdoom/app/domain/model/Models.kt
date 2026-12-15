package com.iptvdoom.app.domain.model

/** Tipo de contenido de una entrada de la lista. */
enum class ContentType { LIVE, MOVIE, SERIES }

/** Origen de una lista. */
enum class PlaylistType { M3U_URL, M3U_FILE, XTREAM }

/** Lista IPTV configurada por el usuario (modelo de dominio). */
data class Playlist(
    val id: Long,
    val name: String,
    val type: PlaylistType,
    val url: String,
    val username: String?,
    val password: String?,
    val epgUrl: String?,
    val userAgent: String?,
    val lastUpdated: Long,
    val channelCount: Int,
)

/** Canal, película o serie (modelo de dominio). */
data class Channel(
    val key: String,
    val playlistId: Long,
    val name: String,
    val streamUrl: String,
    val logo: String?,
    val group: String,
    val tvgId: String?,
    val tvgName: String?,
    val country: String?,
    val language: String?,
    val type: ContentType,
    val catchupDays: Int,
    val catchupSource: String?,
    val streamId: Long?,
    val seriesId: Long?,
    val userAgent: String?,
    val referrer: String?,
    val plot: String?,
    val rating: String?,
)

/** Programa de la EPG. */
data class Program(
    val channelId: String,
    val start: Long,
    val end: Long,
    val title: String,
    val description: String?,
) {
    fun isLive(now: Long = System.currentTimeMillis()) = now in start until end
    fun progress(now: Long = System.currentTimeMillis()): Float =
        if (end <= start) 0f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

/** Programa actual y siguiente de un canal. */
data class NowNext(val now: Program?, val next: Program?)

/** Episodio de una serie Xtream. */
data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val streamUrl: String,
    val image: String?,
    val plot: String?,
    val durationSecs: Long?,
    /** Fecha de emisión "aaaa-mm-dd" (si el proveedor la da). */
    val airDate: String? = null,
)

/** Grupo/categoría con número de elementos. */
data class Group(val name: String, val count: Int, val locked: Boolean)

/**
 * Petición de reproducción que viaja de la interfaz al reproductor.
 * [isLive] decide si se ofrece timeshift/zapping o reanudación VOD.
 */
data class PlaybackRequest(
    val key: String,
    val title: String,
    val url: String,
    val logo: String?,
    val isLive: Boolean,
    val userAgent: String?,
    val referrer: String?,
    val playlistId: Long,
    val group: String?,
    val subtitle: String? = null,
    /** Identificadores para el seguimiento (Trakt); null = no se registra. */
    val tracking: com.iptvdoom.app.domain.integrations.TrackedItem? = null,
    /** Ficha de origen (addonDetail/{type}/{id}) para volver desde "Continuar viendo". */
    val detailType: String? = null,
    val detailId: String? = null,
)
