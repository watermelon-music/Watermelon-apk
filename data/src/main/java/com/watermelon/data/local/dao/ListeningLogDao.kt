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
