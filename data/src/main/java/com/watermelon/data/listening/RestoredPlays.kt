package com.watermelon.data.listening

/**
 * Tells plays heard on this phone from plays rebuilt out of the cloud's day totals (after signing
 * in again, a reinstall or on a new phone). The totals don't hold exact times, so rebuilt plays
 * sit on whole minutes; real plays never do. Only real plays may be uploaded.
 */
object RestoredPlays {
    private const val MINUTE_MS = 60_000L

    fun isRestored(playedAt: Long): Boolean = playedAt % MINUTE_MS == 0L

    /** Time for the [index]th rebuilt play in the part of the day starting at [partStart]. */
    fun restoredTime(partStart: Long, index: Int): Long =
        partStart / MINUTE_MS * MINUTE_MS + index * 11 * MINUTE_MS

    /** [now] for a play heard here, moved by 1 ms in the rare case it falls on a whole minute. */
    fun realTime(now: Long): Long = if (isRestored(now)) now + 1 else now
}
