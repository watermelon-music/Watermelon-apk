package com.watermelon.domain.repository

import com.watermelon.domain.model.Song
import kotlinx.coroutines.flow.Flow

/**
 * External online music catalog.
 * Uses Supabase artist_songs for country trending and YouTube/Jamendo/Audius for search.
 */
interface MusicCatalogRepository {
    fun getTrendingMusic(): Flow<List<Song>>
    fun search(query: String): Flow<List<Song>>
    /** YouTube search run on the phone only — no Watermelon server fallback. Empty on failure. */
    suspend fun searchOnDevice(query: String): List<Song>
    fun getSongsByGenre(genre: String): Flow<List<Song>>
    fun getTrendingByCountry(country: String): Flow<List<Song>>
    fun getActiveBroadcasts(): Flow<List<com.watermelon.domain.model.Broadcast>>
}
