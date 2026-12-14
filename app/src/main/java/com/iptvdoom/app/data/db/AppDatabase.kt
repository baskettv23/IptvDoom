package com.iptvdoom.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.iptvdoom.app.data.db.dao.ChannelDao
import com.iptvdoom.app.data.db.dao.EpgDao
import com.iptvdoom.app.data.db.dao.FavoriteDao
import com.iptvdoom.app.data.db.dao.HistoryDao
import com.iptvdoom.app.data.db.dao.LockedGroupDao
import com.iptvdoom.app.data.db.dao.PlaylistDao
import com.iptvdoom.app.data.db.dao.RecordingDao
import com.iptvdoom.app.data.db.dao.ReminderDao
import com.iptvdoom.app.data.db.entity.ChannelEntity
import com.iptvdoom.app.data.db.entity.EpgChannelEntity
import com.iptvdoom.app.data.db.entity.EpgProgramEntity
import com.iptvdoom.app.data.db.entity.FavoriteEntity
import com.iptvdoom.app.data.db.entity.HistoryEntity
import com.iptvdoom.app.data.db.entity.MetadataCacheEntity
import com.iptvdoom.app.data.db.entity.AddonEntity
import com.iptvdoom.app.data.db.entity.NuvioPluginEntity
import com.iptvdoom.app.data.db.entity.NuvioRepoEntity
import com.iptvdoom.app.data.db.dao.NuvioDao
import com.iptvdoom.app.data.db.dao.AddonDao
import com.iptvdoom.app.data.db.dao.MetadataDao
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.iptvdoom.app.data.db.entity.LockedGroupEntity
import com.iptvdoom.app.data.db.entity.PlaylistEntity
import com.iptvdoom.app.data.db.entity.RecordingEntity
import com.iptvdoom.app.data.db.entity.ReminderEntity

@Database(
    entities = [
        PlaylistEntity::class, ChannelEntity::class, FavoriteEntity::class,
        HistoryEntity::class, EpgProgramEntity::class, EpgChannelEntity::class,
        ReminderEntity::class, LockedGroupEntity::class, RecordingEntity::class,
        MetadataCacheEntity::class, AddonEntity::class, NuvioRepoEntity::class, NuvioPluginEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun epgDao(): EpgDao
    abstract fun reminderDao(): ReminderDao
    abstract fun lockedGroupDao(): LockedGroupDao
    abstract fun recordingDao(): RecordingDao
    abstract fun metadataDao(): MetadataDao
    abstract fun addonDao(): AddonDao
    abstract fun nuvioDao(): NuvioDao

    companion object {
        /** v1 → v2: añade la caché de metadatos sin borrar listas ni favoritos. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `metadata_cache` (" +
                        "`key` TEXT NOT NULL, `title` TEXT NOT NULL, `year` INTEGER, `overview` TEXT, " +
                        "`posterUrl` TEXT, `backdropUrl` TEXT, `rating` REAL, `genres` TEXT, " +
                        "`runtimeMinutes` INTEGER, `imdbId` TEXT, `tmdbId` INTEGER, `source` TEXT NOT NULL, " +
                        "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
            }
        }

        /** v4 → v5: índices para cargar películas y series al instante. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channels_playlistId_type_sortOrder` ON `channels` (`playlistId`, `type`, `sortOrder`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channels_playlistId_type_groupTitle_sortOrder` ON `channels` (`playlistId`, `type`, `groupTitle`, `sortOrder`)")
            }
        }

        /** v3 → v4: repositorios y plugins de Nuvio. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `nuvio_repos` (`url` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, PRIMARY KEY(`url`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `nuvio_plugins` (`key` TEXT NOT NULL, `repoUrl` TEXT NOT NULL, " +
                        "`pluginId` TEXT NOT NULL, `name` TEXT NOT NULL, `version` TEXT NOT NULL, `description` TEXT, " +
                        "`logo` TEXT, `types` TEXT NOT NULL, `codePath` TEXT NOT NULL, `enabled` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_nuvio_plugins_repoUrl` ON `nuvio_plugins` (`repoUrl`)")
            }
        }

        /** v2 → v3: tabla de addons Stremio. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `addons` (" +
                        "`transportUrl` TEXT NOT NULL, `name` TEXT NOT NULL, `manifestJson` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `position` INTEGER NOT NULL, `installedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`transportUrl`))"
                )
            }
        }
    }
}
