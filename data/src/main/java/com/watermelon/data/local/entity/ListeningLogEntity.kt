package com.watermelon.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Every play this phone recorded, kept permanently on the phone (play_history is trimmed after
 * two days). Powers Listening stats, the Recap and "Your favourite artists". [synced] marks rows
 * already in the cloud, so a later backup uploads only the rest.
 */
@Entity(
    tableName = "listening_log",
    indices = [Index("playedAt"), Index("songId")]
)
data class ListeningLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val listenedMs: Long,
    val playedAt: Long,
    val synced: Boolean
)
