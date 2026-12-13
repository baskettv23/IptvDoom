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
import com.iptvdoom.app.data.db.entity.LockedGroupEntity
import com.iptvdoom.app.data.db.entity.PlaylistEntity
import com.iptvdoom.app.data.db.entity.RecordingEntity
import com.iptvdoom.app.data.db.entity.ReminderEntity

@Database(
    entities = [
        PlaylistEntity::class, ChannelEntity::class, FavoriteEntity::class,
        HistoryEntity::class, EpgProgramEntity::class, EpgChannelEntity::class,
        ReminderEntity::class, LockedGroupEntity::class, RecordingEntity::class,
    ],
    version = 1,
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
}
