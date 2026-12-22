package com.watermelon.data.repository

import com.watermelon.domain.blend.BlendMixer
import com.watermelon.domain.model.BlendTasteSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlendMixerTest {
    private fun s(id: String, title: String, artist: String = "Artist $id", weight: Int = 1) =
        BlendTasteSong(id, title, artist, null, null, weight)

    @Test
    fun `songs both like come first, strongest first`() {
        val a = listOf(s("1", "Alpha", weight = 1), s("2", "Bravo", weight = 9), s("3", "Charlie"))
        val b = listOf(s("2", "Bravo", weight = 2), s("1", "Alpha", weight = 1), s("4", "Delta"))
        val mix = BlendMixer.mix(a, b)
        assertEquals(listOf("2", "1"), mix.take(2).map { it.songId })
    }

    @Test
    fun `then alternates between the two people`() {
        val a = listOf(s("a1", "A one", weight = 3), s("a2", "A two", weight = 2))
        val b = listOf(s("b1", "B one", weight = 3), s("b2", "B two", weight = 2))
        assertEquals(listOf("a1", "b1", "a2", "b2"), BlendMixer.mix(a, b).map { it.songId })
    }

    @Test
    fun `same song under another upload counts as shared and appears once`() {
        val a = listOf(s("x1", "Perfect (Official Music Video)", "Ed Sheeran"))
        val b = listOf(s("x2", "Ed Sheeran - Perfect", "Ed Sheeran"), s("x3", "Shape of You", "Ed Sheeran"))
        val mix = BlendMixer.mix(a, b)
        assertEquals(listOf("x1", "x3"), mix.map { it.songId })
    }

    @Test
    fun `drops non-music and respects the size`() {
        val a = (1..40).map { s("a$it", "Song A$it") } + s("pod", "Podcast Episode 4")
        val b = (1..40).map { s("b$it", "Song B$it") }
        val mix = BlendMixer.mix(a, b)
        assertEquals(BlendMixer.BLEND_SIZE, mix.size)
        assertTrue(mix.none { it.songId == "pod" })
        assertEquals(mix.size, mix.map { it.songId }.toSet().size)
    }

    @Test
    fun `taste weights favourites above plays and counts repeats`() {
        val favs = listOf(s("f", "Fav"))
        val plays = listOf(s("p", "Played"), s("p", "Played"), s("p", "Played"), s("f", "Fav"))
        val taste = BlendMixer.taste(favs, plays)
        assertEquals("f", taste.first().songId)
        assertEquals(6, taste.first().weight)
        assertEquals(3, taste.first { it.songId == "p" }.weight)
    }

    @Test
    fun `works with only one person's taste`() {
        val mix = BlendMixer.mix(listOf(s("a", "Alone")), emptyList())
        assertEquals(listOf("a"), mix.map { it.songId })
    }
}
