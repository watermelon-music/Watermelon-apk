package com.watermelon.data.repository

import com.watermelon.domain.model.Song
import kotlin.random.Random

/**
 * Picks the best next songs from every source at once instead of taking whichever source
 * answered first. Pure logic (no I/O), so it is unit-tested.
 *
 * Score per candidate:
 *  - Source rank: YouTube's own "Up next" (strongest, by position), the related-artist engine
 *    (by position), songs other listeners play together with this one, today's mix.
 *  - Agreement: found by more than one source → big boost.
 *  - You: played this after the current song before (transitions), liked it, play the artist a lot.
 *  - Penalties: you skipped this song / often skip this artist.
 * Then a greedy pick keeps variety: never the same artist twice in a row, at most
 * [MAX_PER_ARTIST] per artist in a batch, and no near-duplicate titles (live / slowed / lyric
 * versions of one song). About one pick in ten is a discovery: the best song by an artist the
 * user hasn't played, so the queue doesn't only repeat what they already know.
 */
internal object UpNextRanker {

    data class Signals(
        /** songId → how often you heard it right after the current song. */
        val transitions: Map<String, Double> = emptyMap(),
        val likedIds: Set<String> = emptySet(),
        /** normalised artist → plays. */
        val artistPlays: Map<String, Double> = emptyMap(),
        /** songId → skips. All counts fade with time (see [TasteSignals]). */
        val skips: Map<String, Double> = emptyMap(),
        /** normalised artist → skips. */
        val artistSkips: Map<String, Double> = emptyMap()
    )

    /** A chosen song and, in a few words, why. */
    data class Pick(val song: Song, val reason: String)

    const val MAX_PER_ARTIST = 2
    private const val DISCOVERY_SHARE = 0.1

    fun rank(
        current: Song,
        youtubeUpNext: List<Song>,
        engine: List<Song>,
        dailyMix: List<Song>,
        signals: Signals,
        exclude: Set<String>,
        count: Int,
        playedTogether: List<Song> = emptyList(),
        random: Random = Random.Default
    ): List<Pick> {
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
        add(playedTogether, base = 2.5, spread = 2.0)
        add(dailyMix, base = 1.5, spread = 0.5)

        val currentArtist = artistKey(current.artistName)
        val currentTitle = titleKey(current.title)
        val ranked = byId.values.mapNotNull { s ->
            if (titleKey(s.title) == currentTitle) return@mapNotNull null // another version of this song
            var score = scores[s.id] ?: 0.0
            score += ((sources[s.id] ?: 1) - 1) * 2.5
            score += minOf(signals.transitions[s.id] ?: 0.0, 3.0) * 1.5
            if (s.id in signals.likedIds) score += 2.0
            val artist = artistKey(s.artistName)
            score += minOf(signals.artistPlays[artist] ?: 0.0, 6.0) * 0.35
            if (artist == currentArtist) score += 0.5
            score -= minOf(signals.skips[s.id] ?: 0.0, 1.5) * 4.0
            // Skipped more than heard; a favourite artist with a few skips isn't punished.
            val artistSkips = signals.artistSkips[artist] ?: 0.0
            if (artistSkips >= 2.5 && artistSkips > (signals.artistPlays[artist] ?: 0.0)) score -= minOf(artistSkips, 8.0) * 0.4
            s to score
        }.sortedByDescending { it.second }

        // Greedy pick with variety rules; relax them only if there aren't enough songs.
        val picked = ArrayList<Pick>(count)
        val perArtist = HashMap<String, Int>()
        val titles = HashSet<String>().apply { add(currentTitle) }
        val left = ranked.map { it.first }.toMutableList()
        var lastArtist = currentArtist
        fun isNew(s: Song) = artistKey(s.artistName).let { it != currentArtist && it !in signals.artistPlays } &&
            s.id !in signals.likedIds && s.id !in signals.skips
        fun fits(s: Song): Boolean {
            val artist = artistKey(s.artistName)
            return artist != lastArtist && (perArtist[artist] ?: 0) < MAX_PER_ARTIST
        }
        val together = playedTogether.mapTo(HashSet()) { it.id }
        while (picked.size < count) {
            left.removeAll { titleKey(it.title) in titles }
            // Someone without any plays has no "usual", so nothing counts as a discovery.
            val discovery = if (signals.artistPlays.isNotEmpty() && random.nextDouble() < DISCOVERY_SHARE) left.firstOrNull { fits(it) && isNew(it) } else null
            val s = discovery ?: left.firstOrNull(::fits) ?: left.firstOrNull() ?: break
            left.remove(s)
            picked += Pick(s, if (discovery != null) "New for you" else reason(s, current, signals, together))
            titles += titleKey(s.title)
            lastArtist = artistKey(s.artistName)
            perArtist.merge(lastArtist, 1, Int::plus)
        }
        return picked
    }

    /** The strongest true reason; never claims something the user didn't do. */
    private fun reason(s: Song, current: Song, signals: Signals, together: Set<String>): String = when {
        s.id in signals.likedIds -> "You liked this song"
        (signals.transitions[s.id] ?: 0.0) >= 1.5 -> "You often play this next"
        (signals.artistPlays[artistKey(s.artistName)] ?: 0.0) >= 1.5 && shownArtist(s.artistName).isNotEmpty() -> "Because you play ${shownArtist(s.artistName)}"
        s.id in together -> "Played together by other listeners"
        shownArtist(current.artistName).isEmpty() -> ""
        artistKey(s.artistName) == artistKey(current.artistName) -> "More from ${shownArtist(s.artistName)}"
        else -> "Goes with ${shownArtist(current.artistName)}"
    }

    /** Empty when the artist isn't known (e.g. a file without tags). */
    private fun shownArtist(name: String?): String =
        name.orEmpty().removeSuffix(" - Topic").substringBefore(",").trim().takeUnless { it.startsWith("unknown", ignoreCase = true) }.orEmpty()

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
