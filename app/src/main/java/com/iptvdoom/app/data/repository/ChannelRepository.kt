package com.iptvdoom.app.data.repository

import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.FavoriteEntity
import com.iptvdoom.app.data.db.entity.HistoryEntity
import com.iptvdoom.app.data.db.entity.LockedGroupEntity
import com.iptvdoom.app.domain.model.Channel
import com.iptvdoom.app.domain.model.ContentType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.emitAll
import javax.inject.Inject
import javax.inject.Singleton

/** Acceso a canales, favoritos, historial y grupos bloqueados. */
@Singleton
class ChannelRepository @Inject constructor(db: AppDatabase) {
    private val channels = db.channelDao()
    private val favorites = db.favoriteDao()
    private val history = db.historyDao()
    private val locked = db.lockedGroupDao()

    fun groups(playlistId: Long, type: ContentType) = channels.observeGroups(playlistId, type.name)

    fun channels(
        playlistId: Long, type: ContentType, group: String?, query: String,
        country: String?, language: String?,
    ): Flow<List<Channel>> =
        channels.observeChannels(playlistId, type.name, group, query.trim(), country, language)
            .map { list -> list.map { it.toDomain() } }

    /**
     * Igual que [channels], pero primero emite una página corta (muy rápida) y
     * después la lista completa: la pantalla nunca queda en "Cargando".
     */
    fun channelsFast(
        playlistId: Long, type: ContentType, group: String?, query: String,
        country: String?, language: String?,
    ): Flow<List<Channel>> = kotlinx.coroutines.flow.flow {
        val first = channels.channelsPage(playlistId, type.name, group, query.trim(), country, language, FIRST_PAGE)
        if (first.size >= FIRST_PAGE) emit(first.map { it.toDomain() })
        emitAll(channels(playlistId, type, group, query, country, language))
    }

    fun favorites(type: ContentType?): Flow<List<Channel>> =
        channels.observeFavorites(type?.name).map { l -> l.map { it.toDomain() } }

    fun recents(type: ContentType?): Flow<List<Channel>> =
        channels.observeRecents(type?.name).map { l -> l.map { it.toDomain() } }

    fun countries(playlistId: Long, type: ContentType) = channels.observeCountries(playlistId, type.name)
    fun languages(playlistId: Long, type: ContentType) = channels.observeLanguages(playlistId, type.name)

    fun search(query: String): Flow<List<Channel>> =
        channels.search(query.trim()).map { l -> l.map { it.toDomain() } }

    suspend fun get(key: String): Channel? = channels.get(key)?.toDomain()

    /** Canales del mismo grupo para hacer zapping desde el reproductor. */
    suspend fun zapList(playlistId: Long, group: String?): List<Channel> =
        channels.liveChannels(playlistId, group).map { it.toDomain() }

    suspend fun livePage(playlistId: Long, limit: Int, offset: Int): List<Channel> =
        channels.livePage(playlistId, limit, offset).map { it.toDomain() }

    // ---- Favoritos ----
    fun favoriteKeys(): Flow<Set<String>> = favorites.observeKeys().map { it.toSet() }

    suspend fun toggleFavorite(key: String): Boolean {
        return if (favorites.isFavorite(key)) {
            favorites.remove(key); false
        } else {
            favorites.add(FavoriteEntity(key)); true
        }
    }

    // ---- Historial / reanudación ----
    suspend fun markWatched(key: String, title: String, positionMs: Long = 0, durationMs: Long = 0) {
        history.upsert(HistoryEntity(key, title, System.currentTimeMillis(), positionMs, durationMs))
    }

    suspend fun resumePosition(key: String): Long? {
        val h = history.get(key) ?: return null
        if (h.durationMs <= 0 || h.positionMs < 10_000) return null
        // Si ya se vio casi entero, empezar desde el principio
        return if (h.positionMs > h.durationMs * 0.95) null else h.positionMs
    }

    suspend fun lastWatched() = history.last()
    suspend fun clearHistory() = history.clear()

    // ---- Control parental ----
    fun lockedGroups(): Flow<Set<Pair<Long, String>>> =
        locked.observeAll().map { l -> l.map { it.playlistId to it.groupTitle }.toSet() }

    suspend fun setGroupLocked(playlistId: Long, group: String, lock: Boolean) {
        if (lock) locked.lock(LockedGroupEntity(playlistId, group)) else locked.unlock(playlistId, group)
    }

    suspend fun isGroupLocked(playlistId: Long, group: String) = locked.isLocked(playlistId, group)

    companion object { private const val FIRST_PAGE = 120 }
}
