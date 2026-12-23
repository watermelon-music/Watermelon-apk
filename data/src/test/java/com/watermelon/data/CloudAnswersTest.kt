package com.watermelon.data

import com.watermelon.data.cloud.CloudCatalog
import com.watermelon.data.cloud.CloudProfile
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app must read what the Cloudflare Worker really sends, empty fields included. */
class CloudAnswersTest {
    // Same settings as CloudClient.json.
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; coerceInputValues = true }

    @Test
    fun `reads a full profile`() {
        val p = json.decodeFromString(
            CloudProfile.Row.serializer(),
            """{"id":"u1","username":"fresh","display_name":"New","bio":null,"avatar_url":"https://x/v1/avatars/u1/1.jpg","plan":"FREE",
               "plan_expires_at":null,"is_banned":false,"xp_total":1212,"xp_level":3,"rank_tier":"🍃 Sprout Wave","hours_listened":10.0588,
               "minutes_listened":603.5333333333333,"streak_days":14,"longest_streak":14,"songs_played":101,"songs_completed":101,
               "artists_discovered":0,"playlists_created":2,"liked_songs_count":0,"top_genre":null,"top_artist":null,
               "created_at":"2025-05-01T00:00:00.000Z",
               "achievements":[{"badge_id":"first_listener","badge_name":"First Listener","badge_emoji":"🎧","description":null,"unlocked_at":"2026-12-22T10:00:00.000Z"}]}"""
        )
        val s = p.stats()
        assertEquals(101, s.songsPlayed)
        assertEquals(14, s.streakDays)
        assertEquals(java.time.LocalDate.of(2025, 5, 1), s.memberSince)
        assertEquals("First Listener", p.badges().single().name)
        assertEquals(java.time.Instant.parse("2026-12-22T10:00:00Z").toEpochMilli(), p.badges().single().unlockedAt)
    }

    @Test
    fun `reads an account without a name or badges`() {
        val p = json.decodeFromString(
            CloudProfile.Row.serializer(),
            """{"id":"u2","username":null,"display_name":null,"rank_tier":null,"plan":"FREE","is_banned":false,"created_at":null,"achievements":[]}"""
        )
        assertNull(p.username)
        assertEquals("🌱 Seed Listener", p.stats().rankTier)
        assertNull(p.stats().memberSince)
        assertTrue(p.badges().isEmpty())
    }

    @Test
    fun `reads announcements and artists`() {
        val c = json.decodeFromString(
            CloudCatalog.Config.serializer(),
            """{"broadcasts":[{"id":1,"message":"hi","sender":"me","created_at":"2026-12-01T00:00:00.000Z","active":true}],
               "remote_config":{"maintenance_mode":false,"disable_youtube":false,"disable_audius":true,"disable_jamendo":false,"free_max_playlists":5}}"""
        )
        assertEquals("hi", c.broadcasts.single().message)
        assertTrue(c.remote_config!!.disable_audius)
        assertNull(json.decodeFromString(CloudCatalog.Config.serializer(), """{"broadcasts":[],"remote_config":null}""").remote_config)

        val a = json.decodeFromString(
            CloudCatalog.Artists.serializer(),
            """{"artists":[{"id":"a1","name":"A","bio":null,"image_url":null,"banner_url":null,"genres":["pop"],"subscriber_count":5,"song_count":1,
                "verified":true,"is_featured":false,"trending_rank":null,"created_at":"2026-01-01T00:00:00.000Z","updated_at":"2026-01-01T00:00:00.000Z"}],
               "songs":[{"id":7,"artist_id":"a1","song_id":"s","title":"T","duration_ms":1000,"cover_url":null,"play_count":3,"position":0,"created_at":null}]}"""
        )
        assertEquals(listOf("pop"), a.artists.single().genres)
        assertEquals("s", a.songs.single().song_id)
    }
}
