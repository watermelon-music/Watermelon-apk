package com.watermelon.data.repository

import com.watermelon.data.remote.supabase.model.LeaderboardRow
import com.watermelon.domain.model.LeaderboardEntry
import com.watermelon.domain.repository.LeaderboardRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LeaderboardRepositoryImpl @Inject constructor(
    private val client: SupabaseClient,
    private val cloud: com.watermelon.data.cloud.CloudClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags
) : LeaderboardRepository {

    override suspend fun getGlobalLeaderboard(limit: Int): Result<List<LeaderboardEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            if (cloudFlags.profileOnCloud()) {
                return@runCatching cloud.json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(LeaderboardRow.serializer()), cloud.get("/v1/leaderboard?limit=$limit")
                ).map { it.toLeaderboardEntry() }
            }
            val rows = client.postgrest.from("leaderboard_global")
                .select {
                    order("rank_position", io.github.jan.supabase.postgrest.query.Order.ASCENDING)
                }
                .decodeList<LeaderboardRow>()
                .take(limit)
            rows.map { it.toLeaderboardEntry() }
        }
    }

    private fun LeaderboardRow.toLeaderboardEntry() = LeaderboardEntry(
        rank = rank_position,
        userId = user_id,
        username = username ?: "User",
        displayName = display_name,
        avatarUrl = avatar_url,
        xpTotal = xp_total,
        rankTier = rank_tier,
        streakDays = streak_days,
    )
}