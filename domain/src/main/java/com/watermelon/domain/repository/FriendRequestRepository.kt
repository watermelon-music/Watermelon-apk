package com.watermelon.domain.repository

import com.watermelon.domain.model.FriendRequest
import kotlinx.coroutines.flow.StateFlow

interface FriendRequestRepository {
    /** Pending requests sent to you; refreshed by [refresh]. */
    val incoming: StateFlow<List<FriendRequest>>

    /** Pending requests you sent. */
    val outgoing: StateFlow<List<FriendRequest>>

    /** Unread notices (Blend deleted, someone left your playlist, ...). */
    val notices: StateFlow<List<com.watermelon.domain.model.Notice>>

    suspend fun clearNotices(ids: List<String>)

    suspend fun refresh(): Result<Unit>

    /** Sends a Blend request to @[username]. */
    suspend fun sendBlend(username: String): Result<Unit>

    /** Invites @[username] to collaborate on [playlistId] (yours). */
    suspend fun sendCollab(playlistId: String, username: String): Result<Unit>

    /** Accepts or declines [request]; returns it so the caller can finish (e.g. create the Blend). */
    suspend fun respond(request: FriendRequest, accept: Boolean): Result<FriendRequest>

    suspend fun cancel(request: FriendRequest): Result<Unit>
}
