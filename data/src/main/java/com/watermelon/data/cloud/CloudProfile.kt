package com.watermelon.data.cloud

import com.watermelon.domain.model.AchievementBadge
import com.watermelon.domain.model.ProfileStats
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** The signed-in user's profile on Cloudflare: name, photo, plan, XP, streak, rank and badges. */
@Singleton
class CloudProfile @Inject constructor(private val cloud: CloudClient) {

    /** The first call for an account moves its Supabase profile over (done by the Worker). */
    suspend fun get(): Row = cloud.json.decodeFromJsonElement(Row.serializer(), cloud.get("/v1/profile"))

    /** Changes one field, e.g. "username". Throws [CloudHttpException] with the reason when refused. */
    suspend fun set(field: String, value: String) {
        cloud.patch("/v1/profile", JsonObject(mapOf(field to JsonPrimitive(value))))
    }

    /** Uploads a JPEG and makes it the profile photo; returns its address. */
    suspend fun uploadPhoto(jpeg: ByteArray): String =
        cloud.putJpeg("/v1/profile/avatar", jpeg).jsonObject["avatar_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("The server didn't return the photo")

    @Serializable
    data class Row(
        val id: String,
        val username: String? = null,
        val display_name: String? = null,
        val avatar_url: String? = null,
        val plan: String = "FREE",
        val plan_expires_at: String? = null,
        val is_banned: Boolean = false,
        val xp_total: Long = 0,
        val xp_level: Int = 1,
        val rank_tier: String = "🌱 Seed Listener",
        val hours_listened: Float = 0f,
        val minutes_listened: Float = 0f,
        val streak_days: Int = 0,
        val longest_streak: Int = 0,
        val songs_completed: Int = 0,
        val songs_played: Int = 0,
        val artists_discovered: Int = 0,
        val playlists_created: Int = 0,
        val liked_songs_count: Int = 0,
        val top_genre: String? = null,
        val top_artist: String? = null,
        val created_at: String? = null,
        val achievements: List<Badge> = emptyList()
    ) {
        fun stats() = ProfileStats(
            xpTotal = xp_total, xpLevel = xp_level, rankTier = rank_tier, hoursListened = hours_listened,
            minutesListened = minutes_listened, streakDays = streak_days, longestStreak = longest_streak,
            songsCompleted = songs_completed, songsPlayed = songs_played, artistsDiscovered = artists_discovered,
            playlistsCreated = playlists_created, likedSongsCount = liked_songs_count, topGenre = top_genre, topArtist = top_artist,
            memberSince = created_at?.let { runCatching { OffsetDateTime.parse(it).toLocalDate() }.getOrNull() }
        )

        fun badges() = achievements.map {
            AchievementBadge(
                id = it.badge_id, name = it.badge_name, emoji = it.badge_emoji, description = it.description.orEmpty(),
                unlockedAt = it.unlocked_at?.let { t -> runCatching { OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull() }
            )
        }
    }

    @Serializable
    data class Badge(
        val badge_id: String,
        val badge_name: String = "",
        val badge_emoji: String = "",
        val description: String? = null,
        val unlocked_at: String? = null
    )
}
