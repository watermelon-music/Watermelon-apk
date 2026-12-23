package com.watermelon.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.watermelon.data.local.dao.CachedSongDao
import com.watermelon.data.local.dao.DownloadDao
import com.watermelon.data.local.dao.PlaylistCacheDao
import com.watermelon.data.local.dao.RadioStationDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.data.local.entity.CachedPlaylistEntity
import com.watermelon.data.local.entity.CachedPlaylistSongEntity
import com.watermelon.data.local.entity.CachedSongEntity
import com.watermelon.data.local.entity.DownloadedSongEntity
import com.watermelon.data.local.entity.PlayHistoryEntity
import com.watermelon.data.local.entity.RadioStationEntity
import com.watermelon.data.local.entity.SkipEntity
import com.watermelon.data.local.entity.SongScoreEntity
import com.watermelon.data.local.entity.TransitionEntity
import com.watermelon.data.local.entity.UserActionEntity

@Database(
    entities = [CachedSongEntity::class, UserActionEntity::class, RadioStationEntity::class, DownloadedSongEntity::class, CachedPlaylistEntity::class, CachedPlaylistSongEntity::class, TransitionEntity::class, SongScoreEntity::class, PlayHistoryEntity::class, SkipEntity::class, com.watermelon.data.local.entity.ListeningLogEntity::class],
    version = 9,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cachedSongDao(): CachedSongDao
    abstract fun userActionDao(): UserActionDao
    abstract fun radioStationDao(): RadioStationDao
    abstract fun downloadDao(): DownloadDao
    abstract fun playlistCacheDao(): PlaylistCacheDao
    abstract fun transitionDao(): com.watermelon.data.local.dao.TransitionDao
    abstract fun songScoreDao(): com.watermelon.data.local.dao.SongScoreDao
    abstract fun playHistoryDao(): com.watermelon.data.local.dao.PlayHistoryDao
    abstract fun skipDao(): com.watermelon.data.local.dao.SkipDao
    abstract fun listeningLogDao(): com.watermelon.data.local.dao.ListeningLogDao

    companion object {
        /** 8 → 9: adds listening_log and keeps everything else (downloads, likes, caches). */
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listening_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`songId` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `coverUrl` TEXT, " +
                        "`listenedMs` INTEGER NOT NULL, `playedAt` INTEGER NOT NULL, `synced` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_listening_log_playedAt` ON `listening_log` (`playedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_listening_log_songId` ON `listening_log` (`songId`)")
            }
        }
    }
}
