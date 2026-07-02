package com.watermelon.data.remote.supabase.model

import kotlinx.serialization.Serializable

@Serializable
data class ArtistRow(
    val id: String,
    val name: String,
    val bio: String? = null,
    val image_url: String? = null,
    val banner_url: String? = null,
    val genres: List<String> = emptyList(),
    val subscriber_count: Long = 0,
    val song_count: Long = 0,
    val verified: Boolean = false,
    val is_featured: Boolean = false,
    val trending_rank: Int? = null,
    val created_at: String? = null,
    val updated_at: String? = null
)
