package com.watermelon.domain.model

import kotlin.math.abs

/** One sung line and when it starts. Blank text is a pause in the singing. */
data class LyricLine(val startMs: Long, val text: String)

/** Timed lyrics made for one recording of the song, which is [durationMs] long (0 = not known). */
data class TimedLyrics(
    val durationMs: Long,
    val lines: List<LyricLine>,
    /** Written in the script the user chose, so it wins over the others when both fit. */
    val preferred: Boolean = true
)

data class Lyrics(
    val text: String,
    val timed: List<TimedLyrics> = emptyList()
) {
    /**
     * The lines timed for a recording of [durationMs], or null when none fits: the same song exists
     * as single, album and video versions, and another version's times would run ahead or behind.
     */
    fun timedFor(durationMs: Long): List<LyricLine>? {
        if (durationMs <= 0) return null
        return timed
            .filter { it.durationMs > 0 && abs(it.durationMs - durationMs) <= MAX_DIFFERENCE_MS }
            .minWithOrNull(compareBy({ !it.preferred }, { abs(it.durationMs - durationMs) }))
            ?.lines
    }

    private companion object {
        const val MAX_DIFFERENCE_MS = 4_000L
    }
}

/** Index of the line being sung at [positionMs], or -1 before the first one. */
fun List<LyricLine>.lineAt(positionMs: Long): Int {
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid].startMs <= positionMs) low = mid + 1 else high = mid
    }
    return low - 1
}
