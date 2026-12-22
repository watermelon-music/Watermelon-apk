package com.watermelon.data.repository

import com.watermelon.domain.model.Song

/**
 * Picks the best next songs from every source at once instead of taking whichever source
 * answered first. Pure logic (no I/O), so it is unit-tested.
 *
 * Score per candidate:
 *  - Source rank: YouTube's own "Up next" (strongest, by position), the related-artist engine
 *    (by position), today's mix.
 *  - Agreement: found by more than one source → big boost.
 *  - You: played this after the current song before (transitions), liked it, play the artist a lot.
 *  - Penalties: you skipped this song / often skip this artist.
 * Then a greedy pick keeps variety: never the same artist twice in a row, at most
 * [MAX_PER_ARTIST] per artist in a batch, and no near-duplicate titles (live / slowed / lyric
 * versions of one song).
 */
internal object UpNextRanker {

    data class Signals(
        /** songId → times you went from the current song to it. */
        val transitions: Map<String, Int> = emptyMap(),
        val likedIds: Set<String> = emptySet(),
        /** normalised artist → plays in recent history. */
        val artistPlays: Map<String, Int> = emptyMap(),
        val skippedIds: Set<String> = emptySet(),
        /** normalised artist → skips. */
        val artistSkips: Map<String, Int> = emptyMap()
    )

    const val MAX_PER_ARTIST = 2

    fun rank(
        current: Song,
        youtubeUpNext: List<Song>,
        engine: List<Song>,
        dailyMix: List<Song>,
        signals: Signals,
        exclude: Set<String>,
        count: Int
    ): List<Song> {
        val scores = HashMap<String, Double>()
        val sources = HashMap<String, Int>()
        val byId = LinkedHashMap<String, Song>()

        fun add(list: List<Song>, base: Double, spread: Double) {
            val seen = HashSet<String>()
            list.forEachIndexed { i, s ->
                if (s.id.isBlank() || s.id == current.id || s.id in exclude || !seen.add(s.id)) return@forEachIndexed
                byId.putIfAbsent(s.id, s)
                val posWeight = if (list.size <= 1) 1.0 else 1.0 - i.toDouble() / list.size
                scores[s.id] = (scores[s.id] ?: 0.0) + base + spread * posWeight
                sources[s.id] = (sources[s.id] ?: 0) + 1
            }
        }
        add(youtubeUpNext, base = 3.0, spread = 3.0)
        add(engine, base = 1.5, spread = 2.0)
        add(dailyMix, base = 1.5, spread = 0.5)

        val currentArtist = artistKey(current.artistName)
        val currentTitle = titleKey(current.title)
        val ranked = byId.values.mapNotNull { s ->
            if (titleKey(s.title) == currentTitle) return@mapNotNull null // another version of this song
            var score = scores[s.id] ?: 0.0
            score += ((sources[s.id] ?: 1) - 1) * 2.5
            score += minOf(signals.transitions[s.id] ?: 0, 3) * 1.5
            if (s.id in signals.likedIds) score += 2.0
            val artist = artistKey(s.artistName)
            score += minOf(signals.artistPlays[artist] ?: 0, 6) * 0.35
            if (artist == currentArtist) score += 0.5
            if (s.id in signals.skippedIds) score -= 4.0
            val artistSkips = signals.artistSkips[artist] ?: 0
            if (artistSkips >= 3) score -= minOf(artistSkips, 8) * 0.4
            s to score
        }.sortedByDescending { it.second }

        // Greedy pick with variety rules; relax them only if there aren't enough songs.
        val picked = ArrayList<Song>(count)
        val perArtist = HashMap<String, Int>()
        val titles = HashSet<String>().apply { add(currentTitle) }
        var lastArtist = currentArtist
        for (strict in listOf(true, false)) {
            for ((s, _) in ranked) {
                if (picked.size >= count) break
                if (picked.any { it.id == s.id }) continue
                val artist = artistKey(s.artistName)
                val title = titleKey(s.title)
                if (title in titles) continue
                if (strict && (artist == lastArtist || (perArtist[artist] ?: 0) >= MAX_PER_ARTIST)) continue
                picked += s
                titles += title
                perArtist[artist] = (perArtist[artist] ?: 0) + 1
                lastArtist = artist
            }
            if (picked.size >= count) break
        }
        return picked
    }

    /** "DIVINE - Topic", "DIVINEVEVO", "Divine, Karan Aujla" → "divine". */
    fun artistKey(name: String?): String =
        name.orEmpty().lowercase()
            .substringBefore(",").substringBefore(" & ").substringBefore(" feat").substringBefore(" ft.")
            .removeSuffix(" - topic").removeSuffix("vevo").removeSuffix(" official")
            .trim()

    /** "Kesariya (Official Video) | Brahmastra" and "Kesariya - Lyrics" → "kesariya". */
    fun titleKey(title: String?): String {
        var t = title.orEmpty().lowercase()
        t = t.replace(Regex("""[(\[].*?[)\]]"""), " ")
        t = t.split('|', '-', '–', '—', ':').firstOrNull { it.isNotBlank() } ?: t
        t = t.replace(Regex("""\b(official|video|audio|lyrics?|lyrical|full|song|hd|4k|slowed|reverb|sped up|8d|remix|live|version)\b"""), " ")
        return t.replace(Regex("""[^\p{L}\p{N} ]"""), " ").replace(Regex("""\s+"""), " ").trim()
    }
}
