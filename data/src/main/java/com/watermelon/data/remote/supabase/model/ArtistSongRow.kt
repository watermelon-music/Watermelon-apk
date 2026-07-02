package com.watermelon.data.remote.supabase.model

import kotlinx.serialization.Serializable

@Serializable
data class ArtistSongRow(
    val id: Long = 0,
    val artist_id: String,
    val song_id: String,
    val title: String,
    val duration_ms: Long = 0,
    val cover_url: String? = null,
    val play_count: Long = 0,
    val position: Int = 0,
    val created_at: String? = null
)
