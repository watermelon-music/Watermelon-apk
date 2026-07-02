package com.watermelon.data.remote.supabase.model

import kotlinx.serialization.Serializable

/**
 * Represents a row from the `following_feed` Supabase view.
 * This view already joins playlist data with creator profile info.
 */
@Serializable
data class FollowingFeedRow(
    val id: String,
    val creator_id: String,
    val title: String,
    val description: String? = null,
    val image_url: String? = null,
    val tags: List<String> = emptyList(),
    val song_count: Int = 0,
    val like_count: Int = 0,
    val view_count: Int = 0,
    val play_count: Long = 0,
    val save_count: Int = 0,
    val is_official: Boolean = false,
    val is_featured: Boolean = false,
    val created_at: String? = null,
    val updated_at: String? = null,
    val creator_username: String? = null,
    val creator_display_name: String? = null,
    val creator_avatar_url: String? = null,
    val creator_is_verified: Boolean = false,
    val creator_is_admin: Boolean = false
)
