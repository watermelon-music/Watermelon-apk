package com.watermelon.data.repository

import com.watermelon.domain.model.LyricLine
import com.watermelon.domain.model.Lyrics
import com.watermelon.domain.model.TimedLyrics
import com.watermelon.domain.model.lineAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimedLyricsTest {

    @Test
    fun readsTimesRepeatsPausesAndTags() {
        val lines = LrcParser.parse(
            """
            [ar:Someone]
            [length: 02:21]
            [00:11.53] First line
            [00:14.380]Second  <00:14.90>line
            [00:16.93]
            [00:18.00]

            [00:24][01:05.5] Chorus
            [00:26.00]
            [00:28.00] Soon after
            [01:30.00]
            """.trimIndent()
        )
        assertEquals(
            listOf(
                LyricLine(11_530, "First line"), LyricLine(14_380, "Second line"), LyricLine(16_930, ""),
                LyricLine(24_000, "Chorus"), LyricLine(28_000, "Soon after"), LyricLine(65_500, "Chorus")
            ),
            lines
        )
    }

    @Test
    fun offsetMovesLinesEarlier() {
        val lines = LrcParser.parse("[offset:+500]\n[00:01.00] a\n[00:02.00] b\n[00:03.00] c")
        assertEquals(listOf(500L, 1_500L, 2_500L), lines.map { it.startMs })
    }

    @Test
    fun textWithoutRealTimesIsNotTimed() {
        assertTrue(LrcParser.parse("a\nb\nc").isEmpty())
        assertTrue(LrcParser.parse("[00:00.00] a\n[00:00.00] b\n[00:00.00] c").isEmpty())
    }

    @Test
    fun findsTheLineBeingSung() {
        val lines = listOf(LyricLine(1_000, "a"), LyricLine(2_000, "b"), LyricLine(3_000, "c"))
        assertEquals(-1, lines.lineAt(999))
        assertEquals(0, lines.lineAt(1_000))
        assertEquals(1, lines.lineAt(2_999))
        assertEquals(2, lines.lineAt(60_000))
        assertEquals(-1, emptyList<LyricLine>().lineAt(5))
    }

    @Test
    fun usesOnlyTimesMadeForThisRecording() {
        fun version(ms: Long, name: String, preferred: Boolean = true) =
            TimedLyrics(ms, listOf(LyricLine(0, name)), preferred)
        val lyrics = Lyrics("text", listOf(version(139_000, "single"), version(142_000, "album"), version(141_500, "hindi", preferred = false)))
        assertEquals("album", lyrics.timedFor(141_800)!!.single().text)
        assertEquals("single", lyrics.timedFor(138_000)!!.single().text)
        assertNull("a video with a long intro", lyrics.timedFor(175_000))
        assertNull("length not known yet", lyrics.timedFor(0))
    }
}
