package com.watermelon.feature.player

import com.watermelon.domain.model.Song

/**
 * Counts how much of a song was really heard, handing it out in pieces to save. Time only counts
 * while the audio engine holds that same song, so a song that is still loading can't be credited
 * with the previous one's time. A jump forward isn't listening either: a piece is never longer
 * than the real time that passed.
 */
internal class ListeningMeter {
    private var song: Song? = null
    private var countedToMs = 0L
    private var countedAt = 0L

    /** [song] starts in the engine at [positionMs]. */
    fun start(song: Song, positionMs: Long, now: Long) {
        this.song = song
        mark(positionMs, now)
    }

    fun stop() { song = null }

    fun seekedTo(positionMs: Long, now: Long) = mark(positionMs, now)

    /** The time heard since the last piece, if it is at least [minMs]; the next piece starts here. */
    fun take(engineSongId: String?, positionMs: Long, minMs: Long, now: Long): Pair<Song, Long>? {
        val current = song ?: return null
        if (engineSongId != current.id) return null
        if (positionMs < countedToMs) { // repeated or moved back
            mark(positionMs, now)
            return null
        }
        val heard = minOf(positionMs - countedToMs, now - countedAt)
        if (heard < minMs) return null
        mark(positionMs, now)
        return current to heard
    }

    private fun mark(positionMs: Long, now: Long) {
        countedToMs = positionMs
        countedAt = now
    }
}
