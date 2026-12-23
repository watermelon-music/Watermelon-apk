package com.watermelon.data.repository

import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.data.local.entity.UserActionEntity
import com.watermelon.data.local.entity.toSong
import com.watermelon.data.remote.supabase.model.FavoriteRow
import com.watermelon.data.remote.supabase.model.HistoryRow
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.UserActionsRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.jan.supabase.gotrue.SessionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserActionsRepositoryImpl @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    private val userActionDao: UserActionDao,
    private val client: SupabaseClient,
    private val accountGuard: com.watermelon.data.session.AccountDataGuard,
    private val listeningLog: com.watermelon.data.local.dao.ListeningLogDao,
    private val activityLog: com.watermelon.data.listening.ActivityLog,
    private val librarySync: dagger.Lazy<com.watermelon.data.cloud.LibrarySync>,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags
) : UserActionsRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // Each time a session is available: push likes/history made offline, then pull the
        // account's likes so they show on a new install or another phone. (Running only once
        // at startup did nothing when the session hadn't loaded yet.)
        scope.launch {
            client.auth.sessionStatus.collect { status ->
                if (status is SessionStatus.Authenticated) {
                    // Never upload another account's likes or history to this one.
                    accountGuard.ensureOwner(status.session.user?.id)
                    if (cloudFlags.supabaseWrites()) {
                        syncUnsynced()
                        retryRemovals()
                        pullRemoteFavorites()
                    }
                    librarySync.get().sync()
                }
            }
        }
    }

    /** Adds the account's favorites that this phone doesn't have yet (never removes local ones). */
    private suspend fun pullRemoteFavorites() {
        runCatching {
            val remote = fetchRemoteFavorites()
            if (remote.isEmpty()) return
            val localIds = userActionDao.getFavorites().first().map { it.songId }.toSet()
            val removed = pendingRemovals()
            remote.filter { it.id !in localIds && it.id !in removed }.forEach { song ->
                userActionDao.insert(
                    UserActionEntity(
                        songId = song.id,
                        songTitle = song.title,
                        songArtist = song.artistName,
                        songCoverUrl = song.coverUrl,
                        audioUrl = song.audioUrl,
                        actionType = "favorite",
                        syncedToServer = true
                    )
                )
            }
        }.onFailure { Timber.w(it, "Pulling favorites failed") }
    }

    override fun getRecentlyPlayed(): Flow<List<Song>> =
        userActionDao.getRecentlyPlayed().map { list -> list.map { it.toSong() } }

    override fun getFavorites(): Flow<List<Song>> =
        userActionDao.getFavorites().map { list -> list.map { it.toSong() } }

    override suspend fun addToFavorites(song: Song): Result<Unit> = runCatching {
        activityLog.record(com.watermelon.data.listening.ActivityLog.Kind.LIKE, song.artistName)
        setPendingRemoval(song.id, pending = false)
        librarySync.get().favoriteAdded(song.id)
        val insertedId = userActionDao.insert(
            UserActionEntity(
                songId = song.id,
                songTitle = song.title,
                songArtist = song.artistName,
                songCoverUrl = song.coverUrl,
                audioUrl = song.audioUrl,
                actionType = "favorite"
            )
        )
        val userId = getUserId()
        if (userId != null && cloudFlags.supabaseWrites()) {
            runCatching {
                client.postgrest.from("favorites").upsert(
                    FavoriteRow(
                        user_id = userId,
                        song_id = song.id,
                        title = song.title,
                        artist = song.artistName,
                        cover_url = song.coverUrl,
                        audio_url = song.audioUrl
                    )
                )
            }.onSuccess {
                runCatching { userActionDao.markSynced(insertedId) }
            }.onFailure { Timber.e(it, "Supabase addToFavorites failed") }
        }
    }

    override suspend fun removeFromFavorites(songId: String): Result<Unit> = runCatching {
        userActionDao.removeFavorite(songId)
        librarySync.get().favoriteRemoved(songId)
        if (!cloudFlags.supabaseWrites()) return@runCatching
        // Remembered until the server confirms it, so a song unliked offline doesn't come back.
        setPendingRemoval(songId, pending = true)
        getUserId()?.let { deleteRemoteFavorite(it, songId) }
        Unit
    }

    private suspend fun deleteRemoteFavorite(userId: String, songId: String) {
        runCatching {
            client.postgrest.from("favorites").delete {
                filter {
                    eq("user_id", userId)
                    eq("song_id", songId)
                }
            }
        }.onSuccess { setPendingRemoval(songId, pending = false) }
            .onFailure { Timber.e(it, "Supabase removeFromFavorites failed") }
    }

    private suspend fun retryRemovals() {
        val userId = getUserId() ?: return
        pendingRemovals().forEach { deleteRemoteFavorite(userId, it) }
    }

    /** Unlikes the server hasn't confirmed yet. Wiped with the account (AccountDataGuard). */
    private val removalPrefs = context.getSharedPreferences("pending_unlikes", android.content.Context.MODE_PRIVATE)

    private fun pendingRemovals(): Set<String> = removalPrefs.getStringSet("songs", emptySet()).orEmpty().toSet()

    @Synchronized
    private fun setPendingRemoval(songId: String, pending: Boolean) {
        val now = pendingRemovals()
        val next = if (pending) now + songId else now - songId
        if (next != now) removalPrefs.edit().putStringSet("songs", next).apply()
    }

    override suspend fun recordRecentlyPlayed(song: Song, listenedDurationMs: Long): Result<Unit> = runCatching {
        userActionDao.removeRecent(song.id)
        val entity = UserActionEntity(
            songId = song.id,
            songTitle = song.title,
            songArtist = song.artistName,
            songCoverUrl = song.coverUrl,
            audioUrl = song.audioUrl,
            actionType = "recent"
        )
        val insertedId = userActionDao.insert(entity)
        val count = userActionDao.countRecent()
        if (count > 50) userActionDao.trimRecentTo(50)

        // Permanent local log first (stats, Recap, favourite artists); cloud copy below.
        val listenedMs = if (song.durationMs > 0) listenedDurationMs.coerceIn(0, song.durationMs) else listenedDurationMs.coerceAtLeast(0)
        val logId = runCatching {
            // The player reports a play in pieces (0 s at the start, then +10 s): add each piece to
            // the same play instead of making a new one.
            val now = System.currentTimeMillis()
            val last = if (listenedMs > 0) listeningLog.latest() else null
            if (last != null && last.songId == song.id &&
                now - last.playedAt < maxOf(song.durationMs, last.listenedMs + listenedMs) + 10 * 60_000L) {
                listeningLog.addListened(last.id, listenedMs)
                return@runCatching null
            }
            listeningLog.insert(
                com.watermelon.data.local.entity.ListeningLogEntity(
                    songId = song.id, title = song.title, artist = song.artistName, coverUrl = song.coverUrl,
                    listenedMs = listenedMs, playedAt = com.watermelon.data.listening.RestoredPlays.realTime(now), synced = false
                )
            )
        }.onFailure { Timber.w(it, "Local listening log insert failed") }.getOrNull()

        // The uploaded log is what counts; this copy keeps Supabase right for older versions.
        val userId = getUserId()
        if (userId != null && cloudFlags.supabaseWrites()) {
            runCatching {
                client.postgrest.from("listening_history").insert(
                    HistoryRow(
                        user_id = userId,
                        song_id = song.id,
                        title = song.title,
                        artist = song.artistName,
                        cover_url = song.coverUrl,
                        audio_url = song.audioUrl,
                        duration_ms = if (song.durationMs > 0) listenedDurationMs.coerceIn(0, song.durationMs) else listenedDurationMs.coerceAtLeast(0),
                        played_at = Instant.now().toString()
                    )
                )
            }.onSuccess {
                runCatching { userActionDao.markSynced(insertedId) }
                logId?.let { runCatching { listeningLog.markSynced(listOf(it)) } }
            }.onFailure { Timber.e(it, "Supabase history insert failed") }
        }
    }

    private suspend fun fetchRemoteFavorites(): List<Song> {
        val userId = getUserId() ?: return emptyList()
        val rows = client.postgrest.from("favorites")
            .select { filter { eq("user_id", userId) } }
            .decodeList<FavoriteRow>()
        return rows.map {
            Song(
                id = it.song_id,
                title = it.title,
                artistId = "",
                artistName = it.artist ?: "",
                albumId = null,
                albumName = null,
                durationMs = 0,
                coverUrl = it.cover_url,
                audioUrl = it.audio_url,
                genre = null,
                releaseDate = null
            )
        }
    }

    private suspend fun syncUnsynced() {
        val unsynced = runCatching { userActionDao.getUnsynced() }.getOrDefault(emptyList())
        val userId = getUserId() ?: return
        for (entity in unsynced) {
            when (entity.actionType) {
                "recent" -> syncUnsyncedRecent(entity, userId)
                "favorite" -> syncUnsyncedFavorite(entity, userId)
            }
        }
    }

    private suspend fun syncUnsyncedRecent(entity: UserActionEntity, userId: String) {
        runCatching {
            client.postgrest.from("listening_history").insert(
                HistoryRow(
                    user_id = userId,
                    song_id = entity.songId,
                    title = entity.songTitle,
                    artist = entity.songArtist,
                    cover_url = entity.songCoverUrl,
                    audio_url = entity.audioUrl,
                    duration_ms = 0,
                    played_at = Instant.ofEpochMilli(entity.timestamp).toString()
                )
            )
        }.onSuccess {
            runCatching { userActionDao.markSynced(entity.id) }
        }.onFailure { Timber.w(it, "Retry sync recent failed for ${entity.songId}") }
    }

    private suspend fun syncUnsyncedFavorite(entity: UserActionEntity, userId: String) {
        runCatching {
            client.postgrest.from("favorites").upsert(
                FavoriteRow(
                    user_id = userId,
                    song_id = entity.songId,
                    title = entity.songTitle,
                    artist = entity.songArtist,
                    cover_url = entity.songCoverUrl,
                    audio_url = entity.audioUrl
                )
            )
        }.onSuccess {
            runCatching { userActionDao.markSynced(entity.id) }
        }.onFailure { Timber.w(it, "Retry sync favorite failed for ${entity.songId}") }
    }

    private fun getUserId(): String? = client.auth.currentUserOrNull()?.id
}
