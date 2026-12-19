package com.watermelon.domain.repository

import com.watermelon.domain.model.Artist
import com.watermelon.domain.model.Song

/**
 * What YouTube knows about the playing song: its artist (channel) and YouTube's own
 * "Up next" suggestions, with remixes/covers/slowed versions of the same song removed.
 */
data class TrackInsights(
    val artist: Artist?,
    val upNext: List<Song>
)

interface TrackInsightsRepository {
    /** Loads (network) and caches insights for [song]; null if unavailable. Never throws. */
    suspend fun load(song: Song): TrackInsights?

    /** Already-loaded insights for [songId], without any network work. */
    fun cached(songId: String): TrackInsights?
}
