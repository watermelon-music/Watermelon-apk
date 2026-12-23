package com.watermelon.data.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

class SongLevelerTest {
    private val rate = 44_100

    /** Stereo tone whose average level is [db]. */
    private fun tone(db: Double, seconds: Int): ShortArray {
        val amp = 10.0.pow(db / 20) * Math.sqrt(2.0) * 32767
        return ShortArray(rate * seconds * 2) { i -> (amp * sin(2 * PI * 440 * (i / 2) / rate)).toInt().coerceIn(-32768, 32767).toShort() }
    }
    private fun level(s: ShortArray, from: Int = 0) = 10 * log10(s.drop(from).sumOf { (it / 32768.0).pow(2) } / (s.size - from))
    private fun play(l: SongLeveler, s: ShortArray) = s.toList().chunked(4096).flatMap { c -> c.toShortArray().also { l.process(it, it.size) }.toList() }.toShortArray()

    @Test
    fun `a quiet song is raised to the others`() {
        val out = play(SongLeveler(rate, 2), tone(-18.0, 20))
        assertEquals(-10.0, level(out, out.size - rate * 2), 1.0)
    }

    @Test
    fun `a loud song is not touched`() {
        val song = tone(-8.0, 12)
        assertArrayEquals(song, play(SongLeveler(rate, 2), song))
    }

    @Test
    fun `a very quiet recording is raised by ten dB at most, silence not at all`() {
        val out = play(SongLeveler(rate, 2), tone(-30.0, 20))
        assertEquals(-20.0, level(out, out.size - rate * 2), 1.0)
        val silence = ShortArray(rate * 2 * 10)
        assertArrayEquals(silence, play(SongLeveler(rate, 2), silence))
    }

    @Test
    fun `a song heard before starts at the right level`() {
        val l = SongLeveler(rate, 2)
        l.startSong(-18f)
        assertEquals(-10.0, level(play(l, tone(-18.0, 1))), 1.0)
    }

    @Test
    fun `a loud part after a quiet start never clips`() {
        val l = SongLeveler(rate, 2)
        play(l, tone(-20.0, 20))
        val out = play(l, tone(-4.0, 3))
        assertTrue("peak ${out.maxOf { abs(it.toInt()) }}", out.maxOf { abs(it.toInt()) } <= 32768 * 0.971)
    }

    @Test
    fun `the next song is measured on its own`() {
        val l = SongLeveler(rate, 2)
        play(l, tone(-20.0, 20))
        l.startSong(null)
        val song = play(l, tone(-7.0, 12))
        assertEquals(-7.0, level(song, song.size - rate * 2), 0.3)
    }
}
