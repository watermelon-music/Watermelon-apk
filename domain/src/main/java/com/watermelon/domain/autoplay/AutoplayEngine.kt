package com.watermelon.domain.autoplay

import com.watermelon.domain.model.Song

/** A song picked for the user and, in a few words, why (empty if there is no special reason). */
data class SuggestedSong(val song: Song, val reason: String = "")

interface AutoplayEngine {
    suspend fun findNextSong(currentSong: Song, excludeIds: Set<String> = emptySet()): Song?

    /**
     * The best [count] songs to queue after [currentSong], ranked across every source at once.
     * Slower than [findNextSong] (it waits for all sources) but picks better songs.
     */
    suspend fun buildUpNext(currentSong: Song, excludeIds: Set<String>, count: Int): List<SuggestedSong> {
        val out = mutableListOf<Song>()
        repeat(count) { findNextSong(currentSong, excludeIds + out.map { it.id })?.let(out::add) }
        return out.map { SuggestedSong(it) }
    }
    fun isAutoplayEnabled(): Boolean
    fun setAutoplayEnabled(enabled: Boolean)
    suspend fun clearAll()
    suspend fun recordPlayEnd(song: Song, durationMs: Long)
}