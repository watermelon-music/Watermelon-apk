package com.watermelon.domain.model

import kotlinx.serialization.Serializable

/** Where a playlist came from. Stored in `playlists.source`. */
@Serializable
enum class PlaylistSource(val key: String, val label: String) {
    CREATED("created", "Created"),
    BLEND("blend", "Blend"),
    SPOTIFY("spotify", "Spotify"),
    YOUTUBE("youtube", "YouTube"),
    YTMUSIC("ytmusic", "YouTube Music"),
    SHARED("shared", "Shared");

    /** Created and blended playlists are capped; imports are unlimited. */
    val countsTowardLimit: Boolean get() = this == CREATED || this == BLEND

    /** Imported or copied from a friend's QR/link — unlimited. */
    val isImport: Boolean get() = this == SPOTIFY || this == YOUTUBE || this == YTMUSIC || this == SHARED

    companion object {
        /** Max created + blended playlists per user. */
        const val CREATED_LIMIT = 5

        /**
         * From the database column when present; otherwise from the description the app writes
         * on import/blend ("Imported from Spotify · …", "Blend with …"), for rows created before
         * the column existed or read from the offline cache.
         */
        fun resolve(key: String?, description: String?): PlaylistSource {
            entries.firstOrNull { it.key == key }?.let { return it }
            val d = description.orEmpty()
            return when {
                d.startsWith("Imported from YouTube Music") -> YTMUSIC
                d.startsWith("Imported from YouTube") -> YOUTUBE
                d.startsWith("Imported from Spotify") -> SPOTIFY
                d.startsWith("Blend with ") -> BLEND
                d.startsWith("Shared by ") -> SHARED
                else -> CREATED
            }
        }
    }
}
