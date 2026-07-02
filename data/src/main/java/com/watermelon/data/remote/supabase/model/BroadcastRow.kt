package com.watermelon.data.remote.supabase.model

import kotlinx.serialization.Serializable

@Serializable
data class BroadcastRow(
    val id: Int = 0,
    val message: String,
    val sender: String,
    val active: Boolean = true,
    val created_at: String? = null
)
