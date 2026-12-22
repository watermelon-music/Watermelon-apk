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

/** Something a friend did that affects you: deleted your Blend, left or deleted a shared playlist. */
data class Notice(
    val id: String,
    val kind: Kind,
    val fromName: String,
    val fromAvatar: String?,
    val playlistName: String?
) {
    enum class Kind { BLEND_DELETED, COLLAB_LEFT, COLLAB_DELETED }

    val text: String get() = when (kind) {
        Kind.BLEND_DELETED -> "$fromName deleted your Blend"
        Kind.COLLAB_LEFT -> "$fromName left \"${playlistName ?: "a playlist"}\""
        Kind.COLLAB_DELETED -> "$fromName deleted \"${playlistName ?: "a playlist"}\""
    }
}
