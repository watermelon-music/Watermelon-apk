package com.watermelon.data.listening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ListeningStatsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(date: String, hour: Int) = LocalDate.parse(date).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun play(id: String, artist: String, date: String, hour: Int, min: Long = 3) =
        Play(id, "Song $id", artist, "cover_$id", min * 60_000, at(date, hour))

    private val plays = listOf(
        play("a", "DIVINE - Topic", "2026-12-21", 22),
        play("a", "DIVINE", "2026-12-22", 23),
        play("b", "DIVINEVEVO", "2026-12-22", 23),
        play("c", "Arijit Singh", "2026-12-23", 9),
        play("d", "Arijit Singh, Shreya", "2026-12-25", 21),
        Play("skip", "Skipped", "X", null, 10_000, at("2026-12-23", 10)),
        play("old", "Old", "2026-11-01", 10)
    )

    @Test
    fun `week totals, top song, top artist and skips ignored`() {
        val s = ListeningStats.summarize(plays, LocalDate.parse("2026-12-21"), LocalDate.parse("2026-12-27"), zone)
        assertEquals(5, s.plays)
        assertEquals(15, s.minutes)
        assertEquals("a", s.topSongs.first().songId)
        assertEquals("DIVINE", s.topArtists.first().name)
        assertEquals(2, s.uniqueArtists)
        assertEquals(DayPart.NIGHT, s.dayPart)
        assertEquals(7, s.buckets.size)
        assertEquals(3, s.longestStreak)
        assertEquals(4, s.activeDays)
    }

    @Test
    fun `monthly buckets for a year`() {
        val s = ListeningStats.summarize(plays, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), zone, monthly = true)
        assertEquals(12, s.buckets.size)
        assertEquals(3, s.buckets[10])
        assertEquals(15, s.buckets[11])
        assertEquals("old", s.firstPlay?.songId)
    }

    @Test
    fun `week of a date runs monday to sunday`() {
        val (a, b) = ListeningStats.weekOf(LocalDate.parse("2026-12-23"))
        assertEquals(LocalDate.parse("2026-12-21"), a)
        assertEquals(LocalDate.parse("2026-12-27"), b)
        assertTrue(ListeningStats.summarize(emptyList(), a, b, zone).isEmpty)
    }

    @Test
    fun `pieces of one play are joined, separate plays stay separate`() {
        val t = 1_800_000_000_000L
        fun p(id: String, ms: Long, at: Long) = Play(id, id, "A", null, ms, at)
        val rows = listOf(
            p("x", 0, t), p("x", 10_000, t + 10_000), p("x", 10_000, t + 20_000), p("x", 10_000, t + 30_000),
            p("y", 0, t + 40_000), p("y", 10_000, t + 50_000),
            p("x", 0, t + 60 * 60_000) // same song an hour later: a new play
        )
        val merged = ListeningStats.mergePieces(rows)
        assertEquals(3, merged.size)
        assertEquals(30_000L, merged[0].listenedMs)
        assertEquals(10_000L, merged[1].listenedMs)
    }

    @Test
    fun `account totals fill in the part of the year without a song list`() {
        val from = LocalDate.parse("2026-01-01"); val to = LocalDate.parse("2026-12-31")
        val year = ListeningStats.summarize(plays.filter { it.songId != "old" }, from, to, zone, monthly = true)
        val totals = AccountTotals(minutes = 660, entries = 3329, longestStreak = 13, since = LocalDate.parse("2026-06-28"))
        val today = LocalDate.parse("2026-12-26")
        fun with(t: AccountTotals?, on: LocalDate = today) = ListeningStats.withAccountTotals(year, t, on, zone)

        val s = with(totals)
        assertEquals(660, s.minutes)
        assertEquals(13, s.longestStreak)
        assertEquals("the bigger count", 3329, s.plays)
        assertEquals(OlderListening(LocalDate.parse("2026-12-21")), s.older)
        assertEquals("songs stay as they were", year.topSongs, s.topSongs)

        assertEquals("nothing is missing", null, with(totals.copy(minutes = year.minutes + 5)).older)
        assertEquals("the plays with songs are more", year.minutes to year.plays, with(AccountTotals(1, 1, 1, totals.since)).let { it.minutes to it.plays })
        assertEquals("offline, never loaded", year, with(null))
        assertEquals("total covers more than this year", year, with(totals.copy(since = LocalDate.parse("2025-06-28"))))
        assertEquals("looking back later", year, with(totals, LocalDate.parse("2027-03-01")))
        assertEquals(660, with(totals, LocalDate.parse("2027-01-01")).minutes)
        assertEquals(s, ListeningStats.bigger(year, s))
        assertEquals(s, ListeningStats.bigger(s, year))
        val month = ListeningStats.summarize(plays, LocalDate.parse("2026-12-01"), to, zone)
        assertEquals(month, ListeningStats.withAccountTotals(month, totals, today, zone))
    }
}
