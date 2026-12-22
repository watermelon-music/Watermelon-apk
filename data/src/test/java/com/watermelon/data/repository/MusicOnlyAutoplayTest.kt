package com.watermelon.data.repository

import com.watermelon.domain.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicOnlyAutoplayTest {
    private fun song(id: String, title: String, artist: String = "Artist $id", ms: Long = 200_000L) =
        Song(id, title, artist, artist, null, null, ms, null, null, null, null)

    @Test
    fun `up next keeps songs and drops podcasts, trailers, interviews and shorts`() {
        val current = song("c", "Kesariya", "Arijit Singh")
        val candidates = listOf(
            song("1", "Tum Hi Ho", "Arijit Singh"),
            song("2", "Arijit Singh Interview with Kapil", "Talk Show"),
            song("3", "Brahmastra Official Trailer", "Dharma"),
            song("4", "The Music Podcast Episode 12", "Pod"),
            song("5", "Short clip", "X", ms = 20_000L),
            song("6", "Channa Mereya", "Arijit Singh")
        )
        val kept = UpNextFilter.filter(current, candidates).map { it.id }
        assertEquals(listOf("1", "6"), kept)
    }
}
