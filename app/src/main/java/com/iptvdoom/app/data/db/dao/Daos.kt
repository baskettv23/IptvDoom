package com.iptvdoom.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.iptvdoom.app.data.db.entity.ChannelEntity
import com.iptvdoom.app.data.db.entity.EpgChannelEntity
import com.iptvdoom.app.data.db.entity.EpgProgramEntity
import com.iptvdoom.app.data.db.entity.FavoriteEntity
import com.iptvdoom.app.data.db.entity.GroupCountRow
import com.iptvdoom.app.data.db.entity.HistoryEntity
import com.iptvdoom.app.data.db.entity.LockedGroupEntity
import com.iptvdoom.app.data.db.entity.MetadataCacheEntity
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.data.db.entity.NuvioPluginEntity
import com.iptvdoom.app.data.db.entity.NuvioRepoEntity
import com.iptvdoom.app.data.db.entity.PlaylistEntity
import com.iptvdoom.app.data.db.entity.RecordingEntity
import com.iptvdoom.app.data.db.entity.ReminderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY id")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY id")
    suspend fun getAll(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun get(id: Long): PlaylistEntity?

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Update
    suspend fun update(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ChannelDao {
    @Query(
        """SELECT groupTitle, COUNT(*) AS count FROM channels
           WHERE playlistId = :playlistId AND type = :type
           GROUP BY groupTitle ORDER BY MIN(sortOrder)"""
    )
    fun observeGroups(playlistId: Long, type: String): Flow<List<GroupCountRow>>

    /** Filtro combinable: grupo, texto, país e idioma (null = sin filtro). */
    @Query(
        """SELECT * FROM channels
           WHERE playlistId = :playlistId AND type = :type
             AND (:group IS NULL OR groupTitle = :group)
             AND (:query = '' OR name LIKE '%' || :query || '%')
             AND (:country IS NULL OR country = :country)
             AND (:language IS NULL OR language = :language)
           ORDER BY sortOrder"""
    )
    fun observeChannels(
        playlistId: Long, type: String, group: String?, query: String,
        country: String?, language: String?,
    ): Flow<List<ChannelEntity>>

    /** Primera página (lo que cabe en pantalla) para mostrar algo al instante. */
    @Query(
        """SELECT * FROM channels
           WHERE playlistId = :playlistId AND type = :type
             AND (:group IS NULL OR groupTitle = :group)
             AND (:query = '' OR name LIKE '%' || :query || '%')
             AND (:country IS NULL OR country = :country)
             AND (:language IS NULL OR language = :language)
           ORDER BY sortOrder LIMIT :limit"""
    )
    suspend fun channelsPage(
        playlistId: Long, type: String, group: String?, query: String,
        country: String?, language: String?, limit: Int,
    ): List<ChannelEntity>

    @Query(
        """SELECT c.* FROM channels c INNER JOIN favorites f ON c.`key` = f.channelKey
           WHERE (:type IS NULL OR c.type = :type) ORDER BY f.addedAt DESC"""
    )
    fun observeFavorites(type: String?): Flow<List<ChannelEntity>>

    @Query(
        """SELECT c.* FROM channels c INNER JOIN history h ON c.`key` = h.channelKey
           WHERE (:type IS NULL OR c.type = :type) ORDER BY h.lastWatched DESC LIMIT :limit"""
    )
    fun observeRecents(type: String?, limit: Int = 60): Flow<List<ChannelEntity>>

    @Query(
        """SELECT DISTINCT country FROM channels WHERE playlistId = :playlistId
           AND type = :type AND country IS NOT NULL AND country != '' ORDER BY country"""
    )
    fun observeCountries(playlistId: Long, type: String): Flow<List<String>>

    @Query(
        """SELECT DISTINCT language FROM channels WHERE playlistId = :playlistId
           AND type = :type AND language IS NOT NULL AND language != '' ORDER BY language"""
    )
    fun observeLanguages(playlistId: Long, type: String): Flow<List<String>>

    @Query("SELECT * FROM channels WHERE name LIKE '%' || :query || '%' ORDER BY type, name LIMIT 300")
    fun search(query: String): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE `key` = :key")
    suspend fun get(key: String): ChannelEntity?

    @Query(
        """SELECT * FROM channels WHERE playlistId = :playlistId AND type = 'LIVE'
           AND (:group IS NULL OR groupTitle = :group) ORDER BY sortOrder"""
    )
    suspend fun liveChannels(playlistId: Long, group: String?): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND type = 'LIVE' ORDER BY sortOrder LIMIT :limit OFFSET :offset")
    suspend fun livePage(playlistId: Long, limit: Int, offset: Int): List<ChannelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<ChannelEntity>)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteForPlaylist(playlistId: Long)

    @Query("SELECT COUNT(*) FROM channels WHERE playlistId = :playlistId")
    suspend fun count(playlistId: Long): Int
}

@Dao
interface FavoriteDao {
    @Query("SELECT channelKey FROM favorites")
    fun observeKeys(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(fav: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE channelKey = :key")
    suspend fun remove(key: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE channelKey = :key)")
    suspend fun isFavorite(key: String): Boolean
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history WHERE channelKey = :key")
    suspend fun get(key: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: HistoryEntity)

    @Query("SELECT * FROM history ORDER BY lastWatched DESC LIMIT 1")
    suspend fun last(): HistoryEntity?

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Dao
interface EpgDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPrograms(programs: List<EpgProgramEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannels(channels: List<EpgChannelEntity>)

    @Query("DELETE FROM epg_programs")
    suspend fun clearPrograms()

    @Query("DELETE FROM epg_channels")
    suspend fun clearChannels()

    @Query("DELETE FROM epg_programs WHERE `end` < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("SELECT id FROM epg_channels WHERE normalizedName = :normalized LIMIT 1")
    suspend fun findChannelIdByName(normalized: String): String?

    @Query(
        """SELECT * FROM epg_programs WHERE epgChannelId = :channelId
           AND `end` > :from AND start < :to ORDER BY start"""
    )
    suspend fun programs(channelId: String, from: Long, to: Long): List<EpgProgramEntity>

    @Query(
        """SELECT * FROM epg_programs WHERE epgChannelId = :channelId
           AND `end` > :now ORDER BY start LIMIT 2"""
    )
    suspend fun nowNext(channelId: String, now: Long): List<EpgProgramEntity>

    @Query("SELECT COUNT(*) FROM epg_programs")
    fun observeCount(): Flow<Int>
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY startTime")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE startTime > :now")
    suspend fun upcoming(now: Long): List<ReminderEntity>

    @Insert
    suspend fun insert(reminder: ReminderEntity): Long

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM reminders WHERE channelKey = :key AND startTime = :start LIMIT 1")
    suspend fun find(key: String, start: Long): ReminderEntity?
}

@Dao
interface LockedGroupDao {
    @Query("SELECT * FROM locked_groups")
    fun observeAll(): Flow<List<LockedGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun lock(entity: LockedGroupEntity)

    @Query("DELETE FROM locked_groups WHERE playlistId = :playlistId AND groupTitle = :group")
    suspend fun unlock(playlistId: Long, group: String)

    @Query("SELECT EXISTS(SELECT 1 FROM locked_groups WHERE playlistId = :playlistId AND groupTitle = :group)")
    suspend fun isLocked(playlistId: Long, group: String): Boolean
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Insert
    suspend fun insert(rec: RecordingEntity): Long

    @Update
    suspend fun update(rec: RecordingEntity)

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun get(id: Long): RecordingEntity?

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE recordings SET status = 'FAILED', error = 'Interrumpida' WHERE status = 'RECORDING'")
    suspend fun markInterrupted()
}

@Dao
interface MetadataDao {
    @Query("SELECT * FROM metadata_cache WHERE `key` = :key")
    suspend fun get(key: String): MetadataCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: MetadataCacheEntity)

    @Query("DELETE FROM metadata_cache")
    suspend fun clear()
}

@Dao
interface AddonDao {
    @Query("SELECT * FROM addons ORDER BY position, installedAt")
    fun observeAll(): Flow<List<AddonEntity>>

    @Query("SELECT * FROM addons ORDER BY position, installedAt")
    suspend fun getAll(): List<AddonEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(addon: AddonEntity)

    @Query("DELETE FROM addons WHERE transportUrl = :url")
    suspend fun delete(url: String)

    @Query("SELECT COALESCE(MAX(position), -1) FROM addons")
    suspend fun maxPosition(): Int
}

@Dao
interface NuvioDao {
    @Query("SELECT * FROM nuvio_repos ORDER BY addedAt")
    fun observeRepos(): Flow<List<NuvioRepoEntity>>

    @Query("SELECT * FROM nuvio_repos ORDER BY addedAt")
    suspend fun repos(): List<NuvioRepoEntity>

    @Query("SELECT * FROM nuvio_plugins ORDER BY repoUrl, name")
    fun observePlugins(): Flow<List<NuvioPluginEntity>>

    @Query("SELECT * FROM nuvio_plugins ORDER BY repoUrl, name")
    suspend fun allPlugins(): List<NuvioPluginEntity>

    @Query("SELECT * FROM nuvio_plugins WHERE enabled = 1 ORDER BY repoUrl, name")
    suspend fun enabledPlugins(): List<NuvioPluginEntity>

    @Query("SELECT * FROM nuvio_plugins WHERE repoUrl = :repo")
    suspend fun pluginsOf(repo: String): List<NuvioPluginEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRepo(repo: NuvioRepoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlugin(plugin: NuvioPluginEntity)

    @Query("DELETE FROM nuvio_plugins WHERE `key` = :key")
    suspend fun deletePlugin(key: String)

    @Query("DELETE FROM nuvio_plugins WHERE repoUrl = :repo")
    suspend fun deletePluginsOf(repo: String)

    @Query("DELETE FROM nuvio_repos WHERE url = :url")
    suspend fun deleteRepo(url: String)
}
