package com.iptvdoom.app.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Playlist
import com.iptvdoom.app.domain.model.PlaylistType
import com.iptvdoom.app.domain.model.Program

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,
    val url: String,
    val username: String? = null,
    val password: String? = null,
    val epgUrl: String? = null,
    val userAgent: String? = null,
    val lastUpdated: Long = 0,
    val channelCount: Int = 0,
) {
    fun toDomain() = Playlist(
        id, name, PlaylistType.valueOf(type), url, username, password,
        epgUrl, userAgent, lastUpdated, channelCount
    )
}

/**
 * Canal/película/serie. La clave es estable entre actualizaciones
 * (playlistId + id Xtream o hash de la URL) para conservar favoritos e historial.
 */
@Entity(
    tableName = "channels",
    foreignKeys = [ForeignKey(
        entity = PlaylistEntity::class,
        parentColumns = ["id"],
        childColumns = ["playlistId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [
        Index("playlistId"),
        Index(value = ["playlistId", "type", "groupTitle"]),
        Index("tvgId"),
        // Para abrir Películas/Series al instante (filtro + orden sin recorrer toda la tabla)
        Index(value = ["playlistId", "type", "sortOrder"]),
        Index(value = ["playlistId", "type", "groupTitle", "sortOrder"]),
    ]
)
data class ChannelEntity(
    @PrimaryKey val key: String,
    val playlistId: Long,
    val name: String,
    val streamUrl: String,
    val logo: String?,
    val groupTitle: String,
    val tvgId: String?,
    val tvgName: String?,
    val country: String?,
    val language: String?,
    val type: String,
    val sortOrder: Int,
    val catchupDays: Int = 0,
    val catchupSource: String? = null,
    val streamId: Long? = null,
    val seriesId: Long? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val plot: String? = null,
    val rating: String? = null,
) {
    fun toDomain() = Channel(
        key = key, playlistId = playlistId, name = name, streamUrl = streamUrl, logo = logo,
        group = groupTitle, tvgId = tvgId, tvgName = tvgName, country = country,
        language = language, type = ContentType.valueOf(type), catchupDays = catchupDays,
        catchupSource = catchupSource, streamId = streamId, seriesId = seriesId,
        userAgent = userAgent, referrer = referrer, plot = plot, rating = rating,
    )
}

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val channelKey: String,
    val addedAt: Long = System.currentTimeMillis(),
)

/** Historial y posición de reanudación de VOD. */
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val channelKey: String,
    val title: String,
    val lastWatched: Long,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

@Entity(
    tableName = "epg_programs",
    indices = [Index(value = ["epgChannelId", "start"])]
)
data class EpgProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epgChannelId: String,
    val start: Long,
    val end: Long,
    val title: String,
    val description: String?,
) {
    fun toDomain() = Program(epgChannelId, start, end, title, description)
}

/** Canal de la EPG con su nombre normalizado, para emparejar canales sin tvg-id. */
@Entity(tableName = "epg_channels", indices = [Index("normalizedName")])
data class EpgChannelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val normalizedName: String,
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelKey: String,
    val channelName: String,
    val programTitle: String,
    val startTime: Long,
)

@Entity(tableName = "locked_groups", primaryKeys = ["playlistId", "groupTitle"])
data class LockedGroupEntity(
    val playlistId: Long,
    val groupTitle: String,
)

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelName: String,
    val filePath: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val sizeBytes: Long = 0,
    /** RECORDING, DONE, FAILED */
    val status: String,
    val error: String? = null,
)

/** Resultado de agrupación (no es tabla). */
data class GroupCountRow(
    @ColumnInfo(name = "groupTitle") val groupTitle: String,
    @ColumnInfo(name = "count") val count: Int,
)

fun PlaylistType.dbValue() = name
fun ContentType.dbValue() = name

/** Caché de fichas de TMDb/OMDb por elemento (evita repetir peticiones). */
@Entity(tableName = "metadata_cache")
data class MetadataCacheEntity(
    @PrimaryKey val key: String,
    val title: String,
    val year: Int?,
    val overview: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val rating: Double?,
    val genres: String?,
    val runtimeMinutes: Int?,
    val imdbId: String?,
    val tmdbId: Int?,
    /** Servicio de origen; "NONE" si no se encontró (para no reintentar en cada visita). */
    val source: String,
    val fetchedAt: Long,
)

/** Addon del protocolo Stremio instalado por el usuario. */
@Entity(tableName = "addons")
data class AddonEntity(
    /** URL base del addon (sin /manifest.json). */
    @PrimaryKey val transportUrl: String,
    val name: String,
    /** Manifiesto en JSON tal cual lo sirvió el addon. */
    val manifestJson: String,
    val enabled: Boolean,
    val position: Int,
    val installedAt: Long,
)

/** Repositorio de plugins de Nuvio (URL de su manifest.json). */
@Entity(tableName = "nuvio_repos")
data class NuvioRepoEntity(
    @PrimaryKey val url: String,
    val name: String,
    val addedAt: Long,
)

/** Plugin de Nuvio; el código JS se guarda en un archivo (codePath). */
@Entity(tableName = "nuvio_plugins", indices = [Index("repoUrl")])
data class NuvioPluginEntity(
    /** repoUrl + "#" + id */
    @PrimaryKey val key: String,
    val repoUrl: String,
    val pluginId: String,
    val name: String,
    val version: String,
    val description: String?,
    val logo: String?,
    /** "movie,tv" */
    val types: String,
    val codePath: String,
    val enabled: Boolean,
    val updatedAt: Long,
)
