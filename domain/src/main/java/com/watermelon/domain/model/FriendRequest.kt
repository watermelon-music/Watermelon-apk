package com.watermelon.domain.model

/** A pending Blend or collaboration request, to you ([incoming]) or from you. */
data class FriendRequest(
    val id: String,
    val kind: Kind,
    val otherUserId: String,
    val otherName: String,
    val otherUsername: String?,
    val otherAvatar: String?,
    val playlistId: String?,
    val playlistName: String?,
    val incoming: Boolean
) {
    enum class Kind { BLEND, COLLAB }
}

/** The database doesn't have requests yet (supabase_requests.sql not run): callers fall back to adding directly. */
class RequestsUnavailableException : IllegalStateException("Requests aren't available yet")
