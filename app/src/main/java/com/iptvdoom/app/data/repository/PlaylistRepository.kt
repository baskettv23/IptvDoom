package com.iptvdoom.app.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.withTransaction
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.ChannelEntity
import com.iptvdoom.app.data.db.entity.PlaylistEntity
import com.iptvdoom.app.data.parser.M3uParser
import com.iptvdoom.app.data.remote.HttpSource
import com.iptvdoom.app.data.remote.XtreamAccount
import com.iptvdoom.app.data.remote.XtreamApi
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.ContentType
import com.iptvdoom.app.domain.model.Playlist
import com.iptvdoom.app.domain.model.PlaylistType
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.retryIO
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Progreso de importación para mostrar en la interfaz. */
data class ImportProgress(val stage: String, val count: Int)

@Singleton
class PlaylistRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val http: HttpSource,
    private val xtream: XtreamApi,
    private val settings: SettingsRepository,
) {
    private val playlistDao = db.playlistDao()
    private val channelDao = db.channelDao()

    fun observePlaylists(): Flow<List<Playlist>> =
        playlistDao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun get(id: Long): Playlist? = playlistDao.get(id)?.toDomain()

    suspend fun addM3uUrl(name: String, url: String, epgUrl: String?, userAgent: String?,
                          onProgress: (ImportProgress) -> Unit): Long {
        val u = url.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw AppException("La URL debe empezar por http:// o https://")
        }
        return addAndLoad(
            PlaylistEntity(
                name = name.ifBlank { Uri.parse(u).host ?: "Lista M3U" },
                type = PlaylistType.M3U_URL.name, url = u,
                epgUrl = epgUrl?.takeIf { it.isNotBlank() },
                userAgent = userAgent?.takeIf { it.isNotBlank() },
            ), onProgress
        )
    }

    suspend fun addM3uFile(name: String, uri: Uri, onProgress: (ImportProgress) -> Unit): Long {
        // Permiso persistente para poder releer el archivo al actualizar
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return addAndLoad(
            PlaylistEntity(
                name = name.ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "Lista local" },
                type = PlaylistType.M3U_FILE.name, url = uri.toString(),
            ), onProgress
        )
    }

    suspend fun addXtream(name: String, server: String, username: String, password: String,
                          onProgress: (ImportProgress) -> Unit): Long {
        if (server.isBlank() || username.isBlank() || password.isBlank()) {
            throw AppException("Completa servidor, usuario y contraseña.")
        }
        val acc = XtreamAccount(server, username.trim(), password.trim())
        onProgress(ImportProgress("Verificando cuenta…", 0))
        xtream.authenticate(acc, null)
        return addAndLoad(
            PlaylistEntity(
                name = name.ifBlank { Uri.parse(acc.base).host ?: "Xtream" },
                type = PlaylistType.XTREAM.name, url = acc.base,
                username = acc.username, password = acc.password,
            ), onProgress
        )
    }

    private suspend fun addAndLoad(entity: PlaylistEntity, onProgress: (ImportProgress) -> Unit): Long {
        val id = playlistDao.insert(entity)
        try {
            refresh(id, onProgress)
        } catch (e: Exception) {
            playlistDao.delete(id) // no dejar listas vacías a medias
            throw e
        }
        settings.setActivePlaylist(id) // la lista recién añadida pasa a ser la activa
        return id
    }

    suspend fun delete(id: Long) {
        playlistDao.delete(id)
        val s = settings.current()
        if (s.activePlaylistId == id) {
            settings.setActivePlaylist(playlistDao.getAll().firstOrNull()?.id ?: -1)
        }
    }

    suspend fun rename(id: Long, name: String, epgUrl: String?) {
        val p = playlistDao.get(id) ?: return
        playlistDao.update(p.copy(name = name, epgUrl = epgUrl?.takeIf { it.isNotBlank() }))
    }

    /**
     * Descarga y vuelve a importar la lista. Los canales se reemplazan en una
     * transacción: si falla la descarga, la lista anterior se conserva.
     */
    suspend fun refresh(id: Long, onProgress: (ImportProgress) -> Unit = {}) {
        val p = playlistDao.get(id) ?: throw AppException("La lista ya no existe.")
        val ua = p.userAgent ?: settings.current().userAgent
        val collected = ArrayList<ChannelEntity>()
        var detectedEpg: String? = null

        when (PlaylistType.valueOf(p.type)) {
            PlaylistType.M3U_URL, PlaylistType.M3U_FILE -> {
                onProgress(ImportProgress("Descargando lista…", 0))
                retryIO {
                    collected.clear()
                    http.open(p.url, ua) { input ->
                        detectedEpg = M3uParser.parse(input) { batch ->
                            batch.forEach { e ->
                                collected += ChannelEntity(
                                    key = "${p.id}:${e.url.hashCode()}:${e.name.hashCode()}",
                                    playlistId = p.id, name = e.name, streamUrl = e.url,
                                    logo = e.logo, groupTitle = e.group, tvgId = e.tvgId,
                                    tvgName = e.tvgName, country = e.country, language = e.language,
                                    type = e.type.name, sortOrder = collected.size,
                                    catchupDays = e.catchupDays, catchupSource = e.catchupSource,
                                    userAgent = e.userAgent, referrer = e.referrer,
                                )
                            }
                            onProgress(ImportProgress("Leyendo canales…", collected.size))
                        }
                        Unit
                    }
                }
            }
            PlaylistType.XTREAM -> {
                val acc = XtreamAccount(p.url, p.username.orEmpty(), p.password.orEmpty())
                val format = settings.current().xtreamFormat.ext
                loadXtream(acc, p.id, ua, format, collected, onProgress)
                detectedEpg = acc.epgUrl()
            }
        }

        if (collected.isEmpty()) throw AppException("La lista no contiene canales válidos.")
        onProgress(ImportProgress("Guardando…", collected.size))
        db.withTransaction {
            channelDao.deleteForPlaylist(p.id)
            collected.chunked(2000).forEach { channelDao.insertAll(it) }
            playlistDao.update(
                p.copy(
                    lastUpdated = System.currentTimeMillis(),
                    channelCount = collected.size,
                    epgUrl = p.epgUrl ?: detectedEpg,
                )
            )
        }
    }

    private suspend fun loadXtream(
        acc: XtreamAccount, playlistId: Long, ua: String?, format: String,
        out: MutableList<ChannelEntity>, onProgress: (ImportProgress) -> Unit,
    ) {
        // Directos
        onProgress(ImportProgress("Cargando canales en vivo…", out.size))
        val liveCats = retryIO { xtream.categories(acc, "get_live_categories", ua) }
        retryIO {
            out.removeAll { it.type == ContentType.LIVE.name }
            xtream.streamArray(acc, "get_live_streams", ua) { m ->
                val sid = m["stream_id"]?.toLongOrNull() ?: return@streamArray
                out += ChannelEntity(
                    key = "$playlistId:L:$sid", playlistId = playlistId,
                    name = m["name"].orEmpty().ifBlank { "Canal $sid" },
                    streamUrl = acc.liveUrl(sid, format),
                    logo = m["stream_icon"]?.takeIf { it.isNotBlank() },
                    groupTitle = liveCats[m["category_id"]] ?: "Sin categoría",
                    tvgId = m["epg_channel_id"]?.takeIf { it.isNotBlank() },
                    tvgName = m["name"], country = null, language = null,
                    type = ContentType.LIVE.name, sortOrder = out.size,
                    catchupDays = if (m["tv_archive"] == "1") m["tv_archive_duration"]?.toIntOrNull() ?: 1 else 0,
                    streamId = sid,
                )
                if (out.size % 500 == 0) onProgress(ImportProgress("Canales en vivo…", out.size))
            }
        }
        // Películas (si falla, se continúa: algunos paneles no ofrecen VOD)
        runCatching {
            onProgress(ImportProgress("Cargando películas…", out.size))
            val vodCats = xtream.categories(acc, "get_vod_categories", ua)
            xtream.streamArray(acc, "get_vod_streams", ua) { m ->
                val sid = m["stream_id"]?.toLongOrNull() ?: return@streamArray
                val ext = m["container_extension"].orEmpty().ifBlank { "mp4" }
                out += ChannelEntity(
                    key = "$playlistId:M:$sid", playlistId = playlistId,
                    name = m["name"].orEmpty(), streamUrl = acc.movieUrl(sid, ext),
                    logo = m["stream_icon"]?.takeIf { it.isNotBlank() },
                    groupTitle = vodCats[m["category_id"]] ?: "Sin categoría",
                    tvgId = null, tvgName = null, country = null, language = null,
                    type = ContentType.MOVIE.name, sortOrder = out.size,
                    streamId = sid, rating = m["rating"], plot = m["plot"],
                )
                if (out.size % 1000 == 0) onProgress(ImportProgress("Películas…", out.size))
            }
        }
        // Series
        runCatching {
            onProgress(ImportProgress("Cargando series…", out.size))
            val serCats = xtream.categories(acc, "get_series_categories", ua)
            xtream.streamArray(acc, "get_series", ua) { m ->
                val sid = m["series_id"]?.toLongOrNull() ?: return@streamArray
                out += ChannelEntity(
                    key = "$playlistId:S:$sid", playlistId = playlistId,
                    name = m["name"].orEmpty(), streamUrl = "",
                    logo = m["cover"]?.takeIf { it.isNotBlank() },
                    groupTitle = serCats[m["category_id"]] ?: "Sin categoría",
                    tvgId = null, tvgName = null, country = null, language = null,
                    type = ContentType.SERIES.name, sortOrder = out.size,
                    seriesId = sid, rating = m["rating"], plot = m["plot"],
                )
            }
        }
    }

    /** Actualiza todas las listas (lo usa el trabajo periódico). */
    suspend fun refreshAll() {
        playlistDao.getAll().forEach { p -> runCatching { refresh(p.id) } }
    }

    fun xtreamAccount(p: Playlist): XtreamAccount? =
        if (p.type == PlaylistType.XTREAM) XtreamAccount(p.url, p.username.orEmpty(), p.password.orEmpty()) else null
}
