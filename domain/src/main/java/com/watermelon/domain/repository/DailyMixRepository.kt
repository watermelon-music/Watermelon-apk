package com.watermelon.domain.repository

import com.watermelon.domain.model.Song
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * A once-a-day mix built on the phone from yesterday's listening. Nothing here touches
 * the Watermelon server or Supabase.
 */
@Serializable
data class DailyMix(
    /** Day the mix was built for, yyyy-MM-dd. */
    val forDate: String,
    /** Day whose history it was built from, yyyy-MM-dd. */
    val basedOnDate: String,
    val playsAnalyzed: Int,
    val topArtists: List<String>,
    val songs: List<Song>
)

interface DailyMixRepository {
    /** The current mix, or null if none has been built yet. */
    val dailyMix: StateFlow<DailyMix?>

    /** Prunes old history and rebuilds the mix, at most once per calendar day. Never throws. */
    suspend fun refreshIfDue()
    /** Forgets the mix (the account on this phone changed). */
    suspend fun clear()

    /** Best unplayed mix song to follow [currentSong], preferring the same artist; null if none. */
    fun pickNext(currentSong: Song, excludeIds: Set<String>): Song?
}
