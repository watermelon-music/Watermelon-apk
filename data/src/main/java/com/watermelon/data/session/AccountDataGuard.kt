package com.watermelon.data.session

import android.content.Context
import com.watermelon.data.local.dao.PlayHistoryDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.data.local.entity.PlayHistoryEntity
import com.watermelon.data.local.entity.UserActionEntity
import com.watermelon.data.remote.supabase.model.HistoryRow
import com.watermelon.domain.autoplay.AutoplayEngine
import com.watermelon.domain.repository.DailyMixRepository
import com.watermelon.domain.repository.PlaylistRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.SessionStatus
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Keeps one account's data from showing up in another. Remembers whose data is on the phone;
 * on logout, or when a different account signs in, it wipes likes, history, Made for You,
 * playlists, Blend state and resume points before anything syncs. Downloaded songs and
 * device settings (theme, streaming quality) stay.
 */
@Singleton
class AccountDataGuard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: SupabaseClient,
    private val userActionDao: UserActionDao,
    private val playHistoryDao: PlayHistoryDao,
    private val listeningLog: com.watermelon.data.local.dao.ListeningLogDao,
    private val tasteLog: com.watermelon.data.listening.TasteLog,
    // Providers: these repositories are created lazily, so the guard can be used by any of them.
    private val autoplayEngine: Provider<AutoplayEngine>,
    private val dailyMixRepository: Provider<DailyMixRepository>,
    private val playlistRepository: Provider<PlaylistRepository>,
    private val cloud: com.watermelon.data.cloud.CloudClient,
    private val cloudFlags: Provider<com.watermelon.data.cloud.CloudFlags>
) {
    private val prefs = context.getSharedPreferences("account_guard", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Watches sign-ins: a different account wipes the previous one's data. Call once at app start.
     * Sign-out is handled by AuthRepository.signOut, not here: an expired login also shows as
     * "not authenticated", and wiping then would lose likes that haven't uploaded yet.
     */
    fun start() {
        scope.launch {
            client.auth.sessionStatus.collect { status ->
                if (status is SessionStatus.Authenticated) status.session.user?.id?.let { id ->
                    // A new owner restores inside ensureOwner; otherwise fill a phone that has no plays.
                    if (!ensureOwner(id)) mutex.withLock { restoreHistory(id) }
                }
            }
        }
    }

    /**
     * Makes [userId] the owner of the local data, wiping the previous account's first.
     * Anything that uploads local data calls this before syncing. Returns true if it wiped.
     */
    suspend fun ensureOwner(userId: String?): Boolean = mutex.withLock {
        val owner = prefs.getString(KEY_OWNER, null)
        if (owner == userId) return@withLock false
        // Signing in for the first time on this install keeps what was played while signed out.
        val wipe = owner != null
        if (wipe) {
            Timber.i("Account changed on this phone; clearing the previous account's data")
            runCatching { userActionDao.clearAll() }.onFailure { Timber.w(it, "Clearing likes/history failed") }
            runCatching { autoplayEngine.get().clearAll() }.onFailure { Timber.w(it, "Clearing play history failed") }
            runCatching { dailyMixRepository.get().clear() }
            runCatching { listeningLog.clearAll() }
            tasteLog.reset()
            runCatching { playlistRepository.get().clearLocalData() }
            PER_ACCOUNT_PREFS.forEach { name ->
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
        prefs.edit().putString(KEY_OWNER, userId).commit()
        if (userId != null) {
            if (wipe) runCatching { playlistRepository.get().refresh() }
            restoreHistory(userId)
        }
        wipe
    }

    /**
     * After a logout or on a new phone, brings back this account's recent plays from its own
     * listening history, so Continue Listening and Made for You are this account's again.
     * Only when the phone has no plays yet: it never mixes into existing history.
     */
    private suspend fun restoreHistory(userId: String) {
        runCatching {
            if (userActionDao.getRecentlyPlayed().first().isNotEmpty()) return
            val since = Instant.ofEpochMilli(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RESTORE_DAYS))
            val rows = if (!cloudFlags.get().supabaseWrites()) recentFromCloud(userId, since) else client.postgrest.from("listening_history").select {
                filter {
                    eq("user_id", userId)
                    gte("played_at", since.toString())
                }
                order("played_at", Order.DESCENDING)
                limit(RESTORE_PLAYS.toLong())
            }.decodeList<HistoryRow>()
            Timber.i("Restore: ${rows.size} plays in this account's history")
            if (rows.isEmpty()) return
            // Oldest first, so the newest play ends up on top everywhere.
            val plays = rows.mapNotNull { row ->
                // Postgres sends "+00:00", which Instant.parse rejects on older Android versions.
                val at = row.played_at?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
                at?.let { row to it }
            }.sortedBy { it.second }
            for ((row, at) in plays) {
                playHistoryDao.insert(
                    PlayHistoryEntity(
                        songId = row.song_id, songTitle = row.title, songArtist = row.artist.orEmpty(),
                        songCoverUrl = row.cover_url, audioUrl = row.audio_url,
                        durationPlayedMs = row.duration_ms, source = "restored", playedAt = at
                    )
                )
            }
            plays.asReversed().distinctBy { it.first.song_id }.take(RESTORE_RECENTS).asReversed().forEach { (row, at) ->
                userActionDao.insert(
                    UserActionEntity(
                        songId = row.song_id, songTitle = row.title, songArtist = row.artist.orEmpty(),
                        songCoverUrl = row.cover_url, audioUrl = row.audio_url,
                        actionType = "recent", timestamp = at, syncedToServer = true
                    )
                )
            }
            dailyMixRepository.get().refreshIfDue()
            Timber.i("Restored ${plays.size} plays from this account's history")
        }.onFailure { Timber.w(it, "Restoring listening history failed") }
    }

    private suspend fun recentFromCloud(userId: String, since: Instant): List<HistoryRow> =
        cloud.json.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(RecentPlay.serializer()), cloud.get("/v1/listen/recent?since=$since")
        ).map {
            HistoryRow(
                user_id = userId, song_id = it.song_id, title = it.title, artist = it.artist, cover_url = it.cover_url,
                audio_url = if (YOUTUBE_ID.matches(it.song_id)) "https://www.youtube.com/watch?v=${it.song_id}" else null,
                duration_ms = it.listened_ms, played_at = it.played_at
            )
        }

    @kotlinx.serialization.Serializable
    private data class RecentPlay(
        val song_id: String, val title: String = "", val artist: String? = null, val cover_url: String? = null,
        val listened_ms: Long = 0, val played_at: String
    )

    private companion object {
        val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")
        const val KEY_OWNER = "owner_user_id"
        const val RESTORE_DAYS = 14L
        const val RESTORE_PLAYS = 500
        const val RESTORE_RECENTS = 50
        val PER_ACCOUNT_PREFS = listOf("resume_positions", "blends", "watermelon_home_state", "playback_session", "listening_log", "artist_taste", "friend_notifier", "activity_log", "library_sync", "pending_unlikes")
    }
}
