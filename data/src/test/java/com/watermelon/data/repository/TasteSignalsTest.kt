package com.watermelon.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteSignalsTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private fun heard(id: String, at: Long, ms: Long = 200_000, artist: String = id, exact: Boolean = true) = Heard(id, artist, ms, at, exact)
    private fun of(current: String, vararg plays: Heard) = TasteSignals.of(current, plays.toList(), emptySet(), now)

    @Test
    fun `a short play is a skip that fades`() {
        assertEquals(1.0, of("c", heard("s", now, 5_000)).skips.getValue("s"), 0.001)
        assertEquals(0.5, of("c", heard("s", now - 14 * day, 5_000)).skips.getValue("s"), 0.001)
    }

    @Test
    fun `never started, playing now and rebuilt plays are not skips`() {
        assertTrue(of("c", heard("s", now - 3, 0)).skips.isEmpty())
        assertTrue(of("c", heard("c", now, 5_000)).skips.isEmpty())
        assertTrue(of("c", heard("s", now - 3, 5_000, exact = false)).skips.isEmpty())
    }

    @Test
    fun `hearing a song again takes the skip back`() {
        assertTrue(of("c", heard("s", now - day, 5_000), heard("s", now - 1_000)).skips.isEmpty())
    }

    @Test
    fun `only a song that was really heard follows another`() {
        val t = now - day
        val signals = of("a", heard("a", t), heard("skipped", t + 200_000, 4_000), heard("b", t + 205_000))
        assertEquals(setOf("b"), signals.transitions.keys)
        assertTrue(of("a", heard("a", t), heard("b", t + 3 * 3_600_000)).transitions.isEmpty()) // hours later
    }

    @Test
    fun `skipped plays don't make an artist a favourite`() {
        val signals = of("c", heard("1", now - 2, 4_000, "ABBA - Topic"), heard("2", now - 1, 200_000, "Dido"))
        assertEquals(setOf("dido"), signals.artistPlays.keys)
        assertEquals(setOf("abba"), signals.artistSkips.keys)
    }
}
