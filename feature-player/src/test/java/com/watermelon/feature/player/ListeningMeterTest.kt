package com.watermelon.feature.player

import com.watermelon.domain.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningMeterTest {
    private fun song(id: String) = Song(
        id = id, title = id, artistId = "", artistName = "", albumId = null, albumName = null,
        durationMs = 200_000, coverUrl = null, audioUrl = null, genre = null, releaseDate = null
    )

    @Test fun `the old song's time is never given to the song that is loading`() {
        val meter = ListeningMeter()
        meter.start(song("old"), 0, now = 0)
        assertEquals("old" to 150_000L, meter.take("old", 150_000, 1_000, now = 150_000)?.let { it.first.id to it.second })
        meter.stop()
        assertNull(meter.take("old", 160_000, 1_000, now = 160_000))
        meter.start(song("new"), 0, now = 161_000)
        assertNull(meter.take("old", 160_000, 1_000, now = 175_000))
        assertEquals(10_000L, meter.take("new", 10_000, 10_000, now = 175_000)?.second)
    }

    @Test fun `continuing part-way doesn't count what was skipped`() {
        val meter = ListeningMeter()
        meter.start(song("a"), 60_000, now = 0)
        assertEquals(10_000L, meter.take("a", 70_000, 10_000, now = 10_000)?.second)
    }

    @Test fun `a jump forward is not listening`() {
        val meter = ListeningMeter()
        meter.start(song("a"), 0, now = 0)
        assertNull(meter.take("a", 120_000, 10_000, now = 4_000))
        assertEquals(10_000L, meter.take("a", 126_000, 10_000, now = 10_000)?.second)
    }

    @Test fun `repeating a song counts on from the start`() {
        val meter = ListeningMeter()
        meter.start(song("a"), 0, now = 0)
        meter.take("a", 200_000, 1_000, now = 200_000)
        assertNull(meter.take("a", 500, 1_000, now = 200_500))
        assertEquals(10_000L, meter.take("a", 10_500, 10_000, now = 210_500)?.second)
    }
}
