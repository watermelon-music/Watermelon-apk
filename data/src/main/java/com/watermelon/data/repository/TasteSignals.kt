package com.watermelon.data.repository

import kotlin.math.pow

/** One play: how long [songId] was really heard, starting at [at] (ms). */
internal data class Heard(val songId: String, val artist: String, val listenedMs: Long, val at: Long, val exactTime: Boolean = true)

/**
 * What the user's own plays say about their taste. Pure logic, worked out on the device.
 * A play under 30 s is a skip. Everything fades: a skip counts half after two weeks, so an old
 * one never hides a song for good.
 */
internal object TasteSignals {
    const val MIN_PLAY_MS = 30_000L
    const val KEEP_DAYS = 90L
    private const val DAY_MS = 86_400_000.0
    private const val HALF_LIFE_DAYS = 14.0
    /** Songs further apart than this were not played one after the other. */
    private const val SAME_SESSION_MS = 30 * 60_000L

    fun of(currentId: String, plays: List<Heard>, liked: Set<String>, now: Long): UpNextRanker.Signals {
        val sorted = plays.sortedBy { it.at }
        // The song playing now isn't over, so it is neither heard nor skipped yet.
        val done = if (sorted.lastOrNull()?.songId == currentId) sorted.dropLast(1) else sorted
        val heard = done.filter { it.listenedMs >= MIN_PLAY_MS }
        // 0 s = it never started (no connection, or tapped past while loading): not an opinion.
        val skipped = done.filter { it.exactTime && it.listenedMs in 1 until MIN_PLAY_MS }
        fun weight(p: Heard) = 0.5.pow((now - p.at).coerceAtLeast(0) / DAY_MS / HALF_LIFE_DAYS)
        fun List<Heard>.weigh(key: (Heard) -> String) = groupBy(key).mapValues { (_, ps) -> ps.sumOf(::weight) }

        val lastHeard = heard.groupBy { it.songId }.mapValues { (_, ps) -> ps.maxOf { it.at } }
        return UpNextRanker.Signals(
            transitions = heard.filter { it.exactTime }.zipWithNext()
                .filter { (a, b) -> a.songId == currentId && b.songId != currentId && b.at - a.at - a.listenedMs < SAME_SESSION_MS }
                .map { it.second }.weigh { it.songId },
            likedIds = liked,
            artistPlays = heard.weigh { UpNextRanker.artistKey(it.artist) },
            // Listening to it again takes a skip back.
            skips = skipped.filter { it.at > (lastHeard[it.songId] ?: 0L) }.weigh { it.songId },
            artistSkips = skipped.weigh { UpNextRanker.artistKey(it.artist) }
        )
    }
}
