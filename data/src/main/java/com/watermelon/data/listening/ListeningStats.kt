package com.watermelon.data.listening

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One play of one song, from the user's own history. */
data class Play(
    val songId: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val listenedMs: Long,
    val playedAt: Long
)

data class RankedSong(val songId: String, val title: String, val artist: String, val coverUrl: String?, val plays: Int, val minutes: Int)
data class RankedArtist(val name: String, val coverUrl: String?, val plays: Int, val minutes: Int, val songs: Int)

enum class DayPart(val label: String, val persona: String, val blurb: String) {
    MORNING("Mornings", "Early Bird", "Most of your music happens before noon."),
    AFTERNOON("Afternoons", "Daydreamer", "Your soundtrack peaks in the afternoon."),
    EVENING("Evenings", "Sunset Listener", "You press play when the sun goes down."),
    NIGHT("Late nights", "Night Owl", "Your best listening happens after 9 pm.")
}

/** Everything the stats screen and the Recap show for one time range. */
data class ListeningSummary(
    val from: LocalDate,
    val to: LocalDate,
    val minutes: Int,
    val plays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val activeDays: Int,
    val longestStreak: Int,
    val topSongs: List<RankedSong>,
    val topArtists: List<RankedArtist>,
    /** Minutes per month (12 values, Jan..Dec) when the range is a year; per day otherwise. */
    val buckets: List<Int>,
    val dayPart: DayPart?,
    /** Share of listening minutes per day part, 0..100. */
    val dayPartShare: Map<DayPart, Int>,
    val busiestDay: LocalDate?,
    val busiestDayMinutes: Int,
    val firstPlay: Play?,
    /** % of minutes that went to the top 5 artists (0..100). */
    val topFiveArtistShare: Int,
    /** % of songs played only once: high = explorer, low = loyal. */
    val discoveryShare: Int,
    /** Set when part of [minutes] and [plays] is older than the song-by-song history. */
    val older: OlderListening? = null
) {
    val isEmpty: Boolean get() = plays == 0
    val hasEnoughForRecap: Boolean get() = plays >= 5 && minutes >= 10
    val listenerType: String get() = when {
        discoveryShare >= 70 -> "Explorer"
        topFiveArtistShare >= 60 -> "Loyal Fan"
        else -> "All-Rounder"
    }
}

/** Account totals kept by the leaderboard since [since]; there is no song list behind them. */
data class AccountTotals(val minutes: Int, val entries: Int, val longestStreak: Int, val since: LocalDate)

/** Songs, artists and days are known only from [songsFrom]. */
data class OlderListening(val songsFrom: LocalDate)

object ListeningStats {

    /**
     * Two counts exist for a year: the plays with their songs, and the account's totals (leaderboard).
     * The bigger one is shown, so listening from before songs were saved isn't missing. Only for the
     * current year (or the one that just ended) and only when the whole total belongs to it.
     */
    fun withAccountTotals(s: ListeningSummary, totals: AccountTotals?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): ListeningSummary {
        val year = s.from.year
        val wholeYear = s.from.dayOfYear == 1 && s.to == s.from.withDayOfYear(s.from.lengthOfYear())
        val stillThatYear = today.year == year || today == LocalDate.of(year + 1, 1, 1)
        if (totals == null || !wholeYear || !stillThatYear || totals.since.year != year) return s
        return s.copy(
            minutes = maxOf(s.minutes, totals.minutes),
            plays = maxOf(s.plays, totals.entries),
            longestStreak = maxOf(s.longestStreak, totals.longestStreak),
            // The two are counted differently; a few minutes apart is not missing history.
            older = if (totals.minutes - s.minutes < MISSING_MINUTES) null else OlderListening(songsFrom(s.firstPlay, today, zone))
        )
    }

    /** The day the song-by-song history starts. */
    fun songsFrom(first: Play?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        first?.takeIf { it.playedAt > 0 }?.let { Instant.ofEpochMilli(it.playedAt).atZone(zone).toLocalDate() } ?: today

    private const val MISSING_MINUTES = 15

    /** The cloud's and the phone's answer for the same dates: the one with more listening. */
    fun bigger(a: ListeningSummary, b: ListeningSummary): ListeningSummary =
        if (b.minutes > a.minutes || (b.minutes == a.minutes && b.plays > a.plays)) b else a

    /**
     * Joins the pieces of one play: older builds saved a song as 0 s + 10 s + 10 s ... rows.
     * Rows of the same song in a row, less than 10 minutes apart, become one play.
     */
    fun mergePieces(rows: List<Play>): List<Play> {
        val out = ArrayList<Play>(rows.size)
        var lastSeen = 0L
        for (r in rows.sortedBy { it.playedAt }) {
            val cur = out.lastOrNull()
            if (cur != null && cur.songId == r.songId && r.playedAt - lastSeen < 10 * 60_000L) {
                out[out.size - 1] = cur.copy(listenedMs = cur.listenedMs + r.listenedMs, coverUrl = cur.coverUrl ?: r.coverUrl)
            } else out += r
            lastSeen = r.playedAt
        }
        return out
    }

    /** Plays shorter than this don't count (skips and accidental taps). */
    const val MIN_PLAY_MS = 30_000L

    fun summarize(all: List<Play>, from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault(), monthly: Boolean = false): ListeningSummary {
        val start = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val plays = all.filter { it.playedAt in start until end && it.listenedMs >= MIN_PLAY_MS }.sortedBy { it.playedAt }
        fun date(p: Play) = Instant.ofEpochMilli(p.playedAt).atZone(zone).toLocalDate()
        fun min(ms: Long) = (ms / 60_000L).toInt()

        val totalMs = plays.sumOf { it.listenedMs }

        val topSongs = plays.groupBy { it.songId }.map { (_, ps) ->
            val p = ps.last()
            RankedSong(p.songId, p.title, displayArtist(p.artist), ps.lastOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl, ps.size, min(ps.sumOf { it.listenedMs }))
        }.sortedWith(compareByDescending<RankedSong> { it.plays }.thenByDescending { it.minutes }).take(10)

        val byArtist = plays.filter { artistKey(it.artist).isNotBlank() }.groupBy { artistKey(it.artist) }
        val topArtists = byArtist.map { (_, ps) ->
            val name = ps.groupingBy { displayArtist(it.artist) }.eachCount().maxByOrNull { it.value }!!.key
            val cover = ps.groupBy { it.songId }.maxByOrNull { it.value.size }?.value?.lastOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
            RankedArtist(name, cover, ps.size, min(ps.sumOf { it.listenedMs }), ps.map { it.songId }.distinct().size)
        }.sortedWith(compareByDescending<RankedArtist> { it.minutes }.thenByDescending { it.plays }).take(10)

        val days = plays.groupBy(::date).mapValues { (_, ps) -> ps.sumOf { it.listenedMs } }
        val busiest = days.maxByOrNull { it.value }

        val buckets = if (monthly) {
            (1..12).map { m -> min(plays.filter { date(it).monthValue == m }.sumOf { it.listenedMs }) }
        } else {
            generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { d -> min(days[d] ?: 0) }.toList()
        }

        val partMs = plays.groupBy { dayPart(Instant.ofEpochMilli(it.playedAt).atZone(zone).hour) }.mapValues { (_, ps) -> ps.sumOf { it.listenedMs } }
        val partShare = DayPart.values().associateWith { p -> if (totalMs == 0L) 0 else ((partMs[p] ?: 0L) * 100 / totalMs).toInt() }

        val artistTotal = topArtists.take(5).sumOf { a -> byArtist.values.firstOrNull { displayArtistFor(it) == a.name }?.sumOf { p -> p.listenedMs } ?: 0L }
        val songPlayCounts = plays.groupingBy { it.songId }.eachCount()

        return ListeningSummary(
            from = from,
            to = to,
            minutes = min(totalMs),
            plays = plays.size,
            uniqueSongs = songPlayCounts.size,
            uniqueArtists = byArtist.size,
            activeDays = days.size,
            longestStreak = longestStreak(days.keys),
            topSongs = topSongs,
            topArtists = topArtists,
            buckets = buckets,
            dayPart = partMs.maxByOrNull { it.value }?.key,
            dayPartShare = partShare,
            busiestDay = busiest?.key,
            busiestDayMinutes = min(busiest?.value ?: 0),
            firstPlay = plays.firstOrNull(),
            topFiveArtistShare = if (totalMs == 0L) 0 else (artistTotal * 100 / totalMs).toInt().coerceIn(0, 100),
            discoveryShare = if (songPlayCounts.isEmpty()) 0 else songPlayCounts.count { it.value == 1 } * 100 / songPlayCounts.size
        )
    }

    private fun displayArtistFor(ps: List<Play>): String =
        ps.groupingBy { displayArtist(it.artist) }.eachCount().maxByOrNull { it.value }!!.key

    fun dayPart(hour: Int): DayPart = when (hour) {
        in 5..11 -> DayPart.MORNING
        in 12..16 -> DayPart.AFTERNOON
        in 17..20 -> DayPart.EVENING
        else -> DayPart.NIGHT
    }

    fun longestStreak(days: Collection<LocalDate>): Int {
        val sorted = days.toSortedSet()
        var best = 0; var run = 0; var prev: LocalDate? = null
        for (d in sorted) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            best = maxOf(best, run); prev = d
        }
        return best
    }

    /** Monday..Sunday week containing [day]. */
    fun weekOf(day: LocalDate): Pair<LocalDate, LocalDate> {
        val start = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return start to start.plusDays(6)
    }

    /** "DIVINE - Topic", "DIVINEVEVO", "Divine, Karan Aujla" → "divine" (for grouping). */
    fun artistKey(name: String?): String = displayArtist(name).lowercase()

    /** "DIVINE - Topic" → "DIVINE"; "A, B" → "A". */
    fun displayArtist(name: String?): String =
        name.orEmpty()
            .substringBefore(",").substringBefore(" & ").substringBefore(" feat").substringBefore(" ft.").substringBefore(" x ")
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""VEVO$"""), "")
            .replace(Regex("""\s+Official$""", RegexOption.IGNORE_CASE), "")
            .trim()
}
