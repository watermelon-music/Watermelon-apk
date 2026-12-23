package com.watermelon.data.listening

import android.content.Context
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import timber.log.Timber
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's listening, kept and organised ON THE PHONE (listening_log). Stats, the Recap and
 * favourite artists are all worked out locally. On first use for an account, that person's own
 * existing cloud history is copied down once, so long-time users start with their full past.
 */
@Singleton
class ListeningRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: SupabaseClient,
    private val authRepository: AuthRepository,
    private val listeningLog: com.watermelon.data.local.dao.ListeningLogDao,
    private val artistRepository: ArtistRepository
) {
    private val mutex = Mutex()
    private val imagePrefs = context.getSharedPreferences("artist_images", Context.MODE_PRIVATE)
    private val logPrefs = context.getSharedPreferences("listening_log", Context.MODE_PRIVATE)

    /** All plays on this phone since [since], oldest first. */
    suspend fun plays(since: LocalDate): List<Play> = withContext(Dispatchers.IO) {
        mutex.withLock { importOnce() }
        val from = since.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        listeningLog.since(from).map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) }
    }

    /** Copies this account's existing cloud history into the local log, once. */
    private suspend fun importOnce() {
        val uid = authRepository.getCurrentUserId() ?: return
        if (logPrefs.getBoolean("imported_$uid", false)) return
        runCatching {
            val rows = remote(uid, LocalDate.now().minusYears(2))
            // Plays recorded on this phone after the migration are already in the log.
            val earliestLocal = listeningLog.since(0).minOfOrNull { it.playedAt } ?: Long.MAX_VALUE
            val toInsert = rows.filter { it.playedAt < earliestLocal }.map {
                com.watermelon.data.local.entity.ListeningLogEntity(
                    songId = it.songId, title = it.title, artist = it.artist, coverUrl = it.coverUrl,
                    listenedMs = it.listenedMs, playedAt = it.playedAt, synced = true
                )
            }
            toInsert.chunked(500).forEach { listeningLog.insertAll(it) }
            logPrefs.edit().putBoolean("imported_$uid", true).apply()
            Timber.i("Listening log: imported ${toInsert.size} plays from the cloud")
        }.onFailure { Timber.w(it, "Listening history import failed; will retry next time") }
    }

    private suspend fun remote(uid: String, since: LocalDate): List<Play> {
        val out = ArrayList<Play>()
        val sinceIso = since.atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime().toString()
        var from = 0L
        while (out.size < MAX_ROWS) {
            val page = client.postgrest.from("listening_history").select(
                io.github.jan.supabase.postgrest.query.Columns.list("song_id", "title", "artist", "cover_url", "duration_ms", "played_at")
            ) {
                filter { eq("user_id", uid); gte("played_at", sinceIso) }
                order("played_at", Order.DESCENDING)
                range(from, from + PAGE - 1)
            }.decodeList<Row>()
            page.mapNotNullTo(out) { it.toPlay() }
            if (page.size < PAGE) break
            from += PAGE
        }
        return out
    }

    /** A real photo of [name] (from artist search), remembered on the phone; null if none found. */
    suspend fun artistImage(name: String): String? = rawArtistImage(name)?.let { ImageSize.hiRes(context, it) }

    private suspend fun rawArtistImage(name: String): String? {
        val key = ListeningStats.artistKey(name)
        if (key.isBlank()) return null
        imagePrefs.getString(key, null)?.let { return it.ifBlank { null } }
        val url = withContext(Dispatchers.IO) {
            runCatching { artistRepository.searchArtists(name).getOrNull()?.firstOrNull { !it.imageUrl.isNullOrBlank() }?.imageUrl }.getOrNull()
        }
        imagePrefs.edit().putString(key, url.orEmpty()).apply()
        return url
    }

    /** Channel link for opening the artist's page, or null. */
    suspend fun artistChannel(name: String): com.watermelon.domain.model.Artist? = withContext(Dispatchers.IO) {
        runCatching { artistRepository.searchArtists(name).getOrNull()?.firstOrNull() }.getOrNull()
    }

    @Serializable
    private data class Row(
        val song_id: String,
        val title: String? = null,
        val artist: String? = null,
        val cover_url: String? = null,
        val duration_ms: Long = 0,
        val played_at: String? = null
    ) {
        fun toPlay(): Play? {
            val at = played_at?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: return null
            return Play(song_id, title.orEmpty(), artist.orEmpty(), cover_url, duration_ms, at)
        }
    }

    private companion object {
        const val PAGE = 1000
        const val MAX_ROWS = 20_000
    }
}
