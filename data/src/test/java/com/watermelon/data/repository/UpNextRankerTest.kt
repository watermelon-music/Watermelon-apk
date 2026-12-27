package com.watermelon.data.repository

import com.watermelon.domain.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextRankerTest {

    private fun song(id: String, artist: String, title: String = "Song $id") =
        Song(id = id, title = title, artistId = artist, artistName = artist, albumId = null, albumName = null,
            durationMs = 200_000, coverUrl = null, audioUrl = null, genre = null, releaseDate = null)

    /** Never picks a discovery, so these tests see the plain ranking. */
    private val usual = object : kotlin.random.Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextDouble() = 0.99
    }
    private val adventurous = object : kotlin.random.Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextDouble() = 0.0
    }

    private val current = song("cur", "Arijit Singh", "Kesariya")

    @Test
    fun `song found by two sources beats a single-source song`() {
        val shared = song("shared", "B")
        val ytOnly = song("yt", "C")
        val out = UpNextRanker.rank(current, listOf(ytOnly, shared), listOf(shared), emptyList(),
            UpNextRanker.Signals(), emptySet(), 2, random = usual).map { it.song }
        assertEquals("shared", out.first().id)
    }

    @Test
    fun `skipped songs sink and excluded songs never appear`() {
        val a = song("a", "A"); val b = song("b", "B"); val c = song("c", "C")
        val out = UpNextRanker.rank(current, listOf(a, b, c), emptyList(), emptyList(),
            UpNextRanker.Signals(skips = mapOf("a" to 1.0)), setOf("c"), 3, random = usual).map { it.song }
        assertEquals(listOf("b", "a"), out.map { it.id })
    }

    @Test
    fun `no artist twice in a row and other versions of the current song are dropped`() {
        val list = listOf(
            song("x1", "X"), song("x2", "X"), song("y1", "Y"),
            song("v", "Arijit Singh", "Kesariya (Lyrics) | Brahmastra")
        )
        val out = UpNextRanker.rank(current, list, emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 3, random = usual).map { it.song }
        assertFalse(out.any { it.id == "v" })
        for (i in 1 until out.size) assertTrue(out[i].artistName != out[i - 1].artistName)
    }

    @Test
    fun `at most two per artist while others exist`() {
        val list = (1..5).map { song("x$it", "X") } + listOf(song("y", "Y"), song("z", "Z"))
        val out = UpNextRanker.rank(current, list, emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 4, random = usual).map { it.song }
        assertTrue(out.count { it.artistName == "X" } <= 2)
    }

    @Test
    fun `title key ignores video tags`() {
        assertEquals(UpNextRanker.titleKey("Kesariya"), UpNextRanker.titleKey("Kesariya (Official Video) | Brahmastra"))
        assertEquals("divine", UpNextRanker.artistKey("DIVINE - Topic"))
    }

    @Test
    fun `a discovery is the best song by an artist never played, and says so`() {
        val list = listOf(song("known", "A"), song("skipped", "B"), song("new", "C"))
        val signals = UpNextRanker.Signals(artistPlays = mapOf("a" to 4.0), skips = mapOf("skipped" to 0.2))
        val pick = UpNextRanker.rank(current, list, emptyList(), emptyList(), signals, emptySet(), 1, random = adventurous).single()
        assertEquals("new" to "New for you", pick.song.id to pick.reason)
        // Without any plays there is no "usual": the best song wins.
        assertEquals("known", UpNextRanker.rank(current, list, emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 1, random = adventurous).single().song.id)
    }

    @Test
    fun `about one pick in ten is a discovery`() {
        val signals = UpNextRanker.Signals(artistPlays = (0..30).associate { "k$it" to 5.0 })
        val random = kotlin.random.Random(7)
        val list = (0..30).map { song("k$it", "k$it") } + (0..30).map { song("n$it", "n$it") }
        val picks = (1..200).flatMap { UpNextRanker.rank(current, list, emptyList(), emptyList(), signals, emptySet(), 10, random = random) }
        assertTrue("${picks.count { it.reason == "New for you" }}", picks.count { it.reason == "New for you" } in 140..260)
    }

    @Test
    fun `reasons are true and other listeners' songs join in`() {
        val signals = UpNextRanker.Signals(likedIds = setOf("l"), artistPlays = mapOf("abba" to 3.0))
        val picks = UpNextRanker.rank(current, listOf(song("l", "L"), song("p", "ABBA - Topic"), song("x", "X")), emptyList(), emptyList(),
            signals, emptySet(), 4, playedTogether = listOf(song("t", "T")), random = usual).associate { it.song.id to it.reason }
        assertEquals(mapOf("l" to "You liked this song", "p" to "Because you play ABBA", "x" to "Goes with Arijit Singh", "t" to "Played together by other listeners"), picks)
    }

    @Test
    fun `an unknown artist gives no reason`() {
        val file = song("f", "Unknown artist", "My recording")
        assertEquals("", UpNextRanker.rank(file, listOf(song("x", "X")), emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 1, random = usual).single().reason)
    }
}
