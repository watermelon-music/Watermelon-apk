package com.watermelon.data.remote.importer

import com.watermelon.domain.importer.MusicFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFilterTest {
    private val song = 210_000L

    @Test
    fun `keeps songs, including ones with tricky words inside`() {
        listOf(
            "Lady Gaga, Bruno Mars - Die With A Smile (Official Music Video)",
            "Codeine Crazy", "Scenery", "Goalkeeper", "Prateek Kuhad - cold/mess",
            "Tum Hi Ho (Lyrics) | Aashiqui 2", "Hanuman Chalisa Bhajan", "Episodes of Love",
            "Reviewer's Lament", "Newsroom Blues", "Bohemian Rhapsody (Remastered 2011)",
            "Shape of You [Official Lyric Video]"
        ).forEach { assertTrue(it, MusicFilter.isMusic(it, song)) }
    }

    @Test
    fun `drops talk, video and clips`() {
        listOf(
            "Joe Rogan Experience #2100 - Podcast", "Behind The Scenes of the album",
            "Dune: Part Two | Official Trailer", "Arijit Singh Interview", "My Morning Vlog",
            "Reaction to Die With A Smile", "Album Review: GNX", "Ep 12 - writing songs",
            "Funny moments compilation", "How To Sing Better", "Song Breakdown Explained"
        ).forEach { assertFalse(it, MusicFilter.isMusic(it, song)) }
    }

    @Test
    fun `drops shorts and long mixes but keeps unknown duration`() {
        assertFalse(MusicFilter.isMusic("Some Song", 25_000L))
        assertFalse(MusicFilter.isMusic("Lofi Hip Hop Radio", 3 * 3600_000L))
        assertTrue(MusicFilter.isMusic("Some Song", 0L))
        assertTrue(MusicFilter.isMusic("Some Long Song", 9 * 60_000L))
    }
}
