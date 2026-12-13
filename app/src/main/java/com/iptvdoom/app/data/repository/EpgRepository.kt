package com.iptvdoom.app.data.repository

import androidx.room.withTransaction
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.parser.XmltvParser
import com.iptvdoom.app.data.remote.HttpSource
import com.iptvdoom.app.data.settings.SettingsRepository
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.NowNext
import com.iptvdoom.app.domain.model.Program
import com.iptvdoom.app.util.AppException
import com.iptvdoom.app.util.retryIO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Descarga, guarda y consulta la guía XMLTV. */
@Singleton
class EpgRepository @Inject constructor(
    private val db: AppDatabase,
    private val http: HttpSource,
    private val settings: SettingsRepository,
) {
    private val dao = db.epgDao()
    private val playlistDao = db.playlistDao()
    private val mutex = Mutex()

    /** Caché canal → id EPG resuelto (por tvg-id o por nombre). */
    private val idCache = ConcurrentHashMap<String, String>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    fun programCount() = dao.observeCount()

    /**
     * Descarga la EPG de todas las listas que la tengan. Conserva 1 día de
     * pasado (para catch-up) y 3 días de futuro.
     */
    suspend fun refreshAll(onProgress: (Int) -> Unit = {}): Int = mutex.withLock {
        val urls = playlistDao.getAll().mapNotNull { it.epgUrl?.takeIf { u -> u.isNotBlank() } }.distinct()
        if (urls.isEmpty()) throw AppException("Ninguna lista tiene una URL de EPG configurada.")
        val s = settings.current()
        val now = System.currentTimeMillis()
        val windowStart = now - 24 * 3600_000L
        val windowEnd = now + 3 * 24 * 3600_000L
        var total = 0
        var lastError: Throwable? = null

        db.withTransaction {
            dao.clearPrograms()
            dao.clearChannels()
        }
        for (url in urls) {
            try {
                total += retryIO {
                    http.open(url, s.userAgent) { input ->
                        XmltvParser.parse(
                            input, windowStart, windowEnd, s.epgOffsetMinutes * 60_000L,
                            onChannels = { dao.insertChannels(it) },
                            onPrograms = { dao.insertPrograms(it); onProgress(total) },
                        )
                    }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        idCache.clear(); missing.clear()
        if (total == 0 && lastError != null) throw lastError!!
        total
    }

    suspend fun cleanup() = dao.deleteOlderThan(System.currentTimeMillis() - 24 * 3600_000L)

    /** Resuelve el id EPG de un canal: tvg-id primero, luego nombre normalizado. */
    private suspend fun epgIdFor(channel: Channel): String? {
        idCache[channel.key]?.let { return it }
        if (channel.key in missing) return null
        val byTvg = channel.tvgId
        val id = if (!byTvg.isNullOrBlank()) byTvg
        else dao.findChannelIdByName(XmltvParser.normalize(channel.tvgName ?: channel.name))
        if (id == null) missing += channel.key else idCache[channel.key] = id
        return id
    }

    suspend fun nowNext(channel: Channel): NowNext {
        val id = epgIdFor(channel) ?: return NowNext(null, null)
        val list = dao.nowNext(id, System.currentTimeMillis()).map { it.toDomain() }
        val now = list.firstOrNull()?.takeIf { it.isLive() }
        val next = if (now != null) list.getOrNull(1) else list.firstOrNull()
        return NowNext(now, next)
    }

    suspend fun programs(channel: Channel, from: Long, to: Long): List<Program> {
        val id = epgIdFor(channel) ?: return emptyList()
        return dao.programs(id, from, to).map { it.toDomain() }
    }
}
