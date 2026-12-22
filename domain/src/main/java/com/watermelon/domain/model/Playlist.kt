package com.watermelon.domain.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

@Serializable
@Parcelize
data class Playlist(
    val id: String,
    val name: String,
    val description: String?,
    val coverUrl: String?,
    val ownerId: String,
    val songs: List<PlaylistSong> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val shareCode: String? = null,
    val isPublic: Boolean = false,
    val shareCount: Long = 0,
    val saveCount: Long = 0,
    val copyCount: Long = 0,
    val source: PlaylistSource = PlaylistSource.CREATED,
    /** Friends with the invite link can add and remove songs. */
    val isCollaborative: Boolean = false,
    /** Invite code for collaborators (owner only). */
    val collabCode: String? = null,
    /** Someone else's playlist this user collaborates on. */
    val isSharedWithMe: Boolean = false
) : Parcelable

/** A person in a collaborative playlist. */
@Serializable
@Parcelize
data class PlaylistMember(
    val userId: String,
    val name: String,
    val avatarUrl: String?,
    val isOwner: Boolean
) : Parcelable

@Serializable
@Parcelize
data class PlaylistSong(
    val songId: String,
    val position: Int,
    val title: String = "",
    val artist: String = "",
    val coverUrl: String? = null,
    val audioUrl: String? = null
) : Parcelable
