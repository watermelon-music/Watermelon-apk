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

    private val current = song("cur", "Arijit Singh", "Kesariya")

    @Test
    fun `song found by two sources beats a single-source song`() {
        val shared = song("shared", "B")
        val ytOnly = song("yt", "C")
        val out = UpNextRanker.rank(current, listOf(ytOnly, shared), listOf(shared), emptyList(),
            UpNextRanker.Signals(), emptySet(), 2)
        assertEquals("shared", out.first().id)
    }

    @Test
    fun `skipped songs sink and excluded songs never appear`() {
        val a = song("a", "A"); val b = song("b", "B"); val c = song("c", "C")
        val out = UpNextRanker.rank(current, listOf(a, b, c), emptyList(), emptyList(),
            UpNextRanker.Signals(skippedIds = setOf("a")), setOf("c"), 3)
        assertEquals(listOf("b", "a"), out.map { it.id })
    }

    @Test
    fun `no artist twice in a row and other versions of the current song are dropped`() {
        val list = listOf(
            song("x1", "X"), song("x2", "X"), song("y1", "Y"),
            song("v", "Arijit Singh", "Kesariya (Lyrics) | Brahmastra")
        )
        val out = UpNextRanker.rank(current, list, emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 3)
        assertFalse(out.any { it.id == "v" })
        for (i in 1 until out.size) assertTrue(out[i].artistName != out[i - 1].artistName)
    }

    @Test
    fun `at most two per artist while others exist`() {
        val list = (1..5).map { song("x$it", "X") } + listOf(song("y", "Y"), song("z", "Z"))
        val out = UpNextRanker.rank(current, list, emptyList(), emptyList(), UpNextRanker.Signals(), emptySet(), 4)
        assertTrue(out.count { it.artistName == "X" } <= 2)
    }

    @Test
    fun `title key ignores video tags`() {
        assertEquals(UpNextRanker.titleKey("Kesariya"), UpNextRanker.titleKey("Kesariya (Official Video) | Brahmastra"))
        assertEquals("divine", UpNextRanker.artistKey("DIVINE - Topic"))
    }
}
