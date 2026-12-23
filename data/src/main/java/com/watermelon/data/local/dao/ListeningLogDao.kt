package com.watermelon.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.watermelon.data.local.entity.ListeningLogEntity

@Dao
interface ListeningLogDao {
    @Insert
    suspend fun insert(row: ListeningLogEntity): Long

    @Insert
    suspend fun insertAll(rows: List<ListeningLogEntity>)

    @Query("SELECT * FROM listening_log WHERE playedAt >= :from ORDER BY playedAt")
    suspend fun since(from: Long): List<ListeningLogEntity>

    /** The newest play heard on this phone. Rows rebuilt from the cloud are left out (see RestoredPlays). */
    @Query("SELECT * FROM listening_log WHERE playedAt % 60000 != 0 ORDER BY playedAt DESC LIMIT 1")
    suspend fun latest(): ListeningLogEntity?

    /** Adds more listened time to a play that is still going (the player reports it every 10 s). */
    @Query("UPDATE listening_log SET listenedMs = listenedMs + :ms WHERE id = :id")
    suspend fun addListened(id: Long, ms: Long)

    @Query("SELECT COUNT(*) FROM listening_log")
    suspend fun count(): Int

    /** For a later cloud backup: plays not uploaded yet. */
    @Query("SELECT * FROM listening_log WHERE synced = 0 ORDER BY playedAt LIMIT :limit")
    suspend fun unsynced(limit: Int): List<ListeningLogEntity>

    @Query("UPDATE listening_log SET synced = 1 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<Long>)

    @Query("DELETE FROM listening_log")
    suspend fun clearAll()
}
