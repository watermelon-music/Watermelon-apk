package com.watermelon.data.repository

import com.watermelon.data.local.phone.PlaylistFileParser
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistFileParserTest {

    @Test
    fun `extended m3u reads title, length and file name`() {
        val entries = PlaylistFileParser.parse(
            "\uFEFF#EXTM3U\r\n#EXTINF:200,Arijit Singh - Kesariya\r\nC:\\Music\\Kesariya.mp3\r\n\r\n#EXTINF:-1,Radio\r\nhttp://stream.example/live\r\n../songs/Tum_Hi_Ho.m4a\r\n"
        )
        assertEquals(3, entries.size)
        assertEquals("Kesariya.mp3", entries[0].fileName)
        assertEquals(200L, entries[0].durationSec)
        assertEquals("Arijit Singh" to "Kesariya", entries[0].artistAndTitle())
        assertEquals(null, entries[1].fileName)
        assertEquals(null, entries[1].durationSec)
        assertEquals("Tum Hi Ho", entries[2].searchText)
        assertEquals("Unknown artist" to "Tum Hi Ho", entries[2].artistAndTitle())
    }

    @Test
    fun `pls file`() {
        val entries = PlaylistFileParser.parse(
            "[playlist]\nFile1=/sdcard/Music/a.mp3\nTitle1=Artist A - Song A\nLength1=180\nFile2=/sdcard/Music/b.flac\nNumberOfEntries=2\nVersion=2"
        )
        assertEquals(2, entries.size)
        assertEquals("a.mp3", entries[0].fileName)
        assertEquals("Artist A" to "Song A", entries[0].artistAndTitle())
        assertEquals(180L, entries[0].durationSec)
        assertEquals("b", entries[1].searchText)
    }
}
