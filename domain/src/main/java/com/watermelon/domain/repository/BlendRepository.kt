package com.watermelon.domain.repository

import com.watermelon.domain.model.BlendInfo
import com.watermelon.domain.model.Playlist

/** Device-first Blends: the phone builds and refreshes the mix; the server only syncs state. */
interface BlendRepository {
    /** Creates (or reopens) a Blend with [partnerId] and returns this user's copy. */
    suspend fun create(partnerId: String): Result<Playlist>

    /**
     * Creates copies of Blends a friend started, rebuilds copies older than
     * [BlendInfo.REFRESH_DAYS] days (or all with [force]), and removes Blends the friend deleted.
     */
    suspend fun sync(force: Boolean = false): Result<Unit>

    /** Who the Blend behind [playlistId] is with, or null if it isn't a Blend. */
    suspend fun infoForPlaylist(playlistId: String): BlendInfo?

    /** Deletes the Blend for both people (each phone removes its own copy). */
    suspend fun delete(playlistId: String): Result<Unit>

    /**
     * The signed-in user's Blend invite link. Sharing a Blend sends this, so the friend gets their
     * own copy of the same Blend instead of a link to this user's (private) playlist.
     */
    suspend fun inviteLink(): String?

    /** The user id for an exact profile username (a leading @ is fine), or null. */
    suspend fun userIdForUsername(username: String): String?
}
