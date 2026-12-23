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
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.github.jan.supabase.postgrest.rpc
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's listening. The PHONE records every play first (listening_log); then a small summary
 * per song per day is uploaded to Supabase (listen_days). After a reinstall or on a new phone the
 * summary is downloaded back once, so stats and the Recap keep the whole history.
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
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** All plays since [since], oldest first (pieces of one play joined). */
    suspend fun plays(since: LocalDate): List<Play> = withContext(Dispatchers.IO) {
        mutex.withLock { restoreOnce() }
        val from = since.atStartOfDay(zone).toInstant().toEpochMilli()
        ListeningStats.mergePieces(listeningLog.since(from).map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) })
    }

    /**
     * Uploads the summary of every day since the last upload (that day included, since it may have
     * grown). Safe to repeat. Returns rows sent.
     */
    suspend fun upload(): Result<Int> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val uid = authRepository.getCurrentUserId() ?: return@runCatching 0
                restoreOnce()
                val key = "uploaded_through_$uid"
                val fromDay = logPrefs.getString(key, null)?.let(LocalDate::parse) ?: LocalDate.now().minusDays(800)
                val from = fromDay.atStartOfDay(zone).toInstant().toEpochMilli()
                val plays = ListeningStats.mergePieces(listeningLog.since(from).map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) })
                    .filter { it.listenedMs >= ListeningStats.MIN_PLAY_MS }
                val rows = summarizeDays(plays)
                rows.chunked(1000).forEach { chunk ->
                    client.postgrest.rpc("upload_listen_days", buildJsonObject { put("p_rows", JsonArray(chunk)) })
                }
                logPrefs.edit().putString(key, LocalDate.now().toString()).apply()
                Timber.i("Listening: uploaded ${rows.size} day rows")
                rows.size
            }.onFailure { Timber.w(it, "Listening upload failed") }
        }
    }

    private fun summarizeDays(plays: List<Play>): List<JsonObject> =
        plays.groupBy { Instant.ofEpochMilli(it.playedAt).atZone(zone).toLocalDate() to it.songId }
            .map { (k, ps) ->
                val parts = ps.groupBy { ListeningStats.dayPart(Instant.ofEpochMilli(it.playedAt).atZone(zone).hour) }
                    .mapValues { (_, v) -> v.sumOf { it.listenedMs } }
                val last = ps.last()
                buildJsonObject {
                    put("day", k.first.toString())
                    put("song_id", k.second)
                    put("title", last.title)
                    put("artist", last.artist)
                    ps.lastOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl?.let { put("cover_url", it) }
                    put("plays", ps.size)
                    put("ms_morning", parts[DayPart.MORNING] ?: 0L)
                    put("ms_afternoon", parts[DayPart.AFTERNOON] ?: 0L)
                    put("ms_evening", parts[DayPart.EVENING] ?: 0L)
                    put("ms_night", parts[DayPart.NIGHT] ?: 0L)
                    put("first_at", Instant.ofEpochMilli(ps.first().playedAt).toString())
                    put("last_at", Instant.ofEpochMilli(last.playedAt + last.listenedMs).toString())
                }
            }

    /** After a reinstall / on a new phone: brings the uploaded history back into the phone's log, once. */
    private suspend fun restoreOnce() {
        val uid = authRepository.getCurrentUserId() ?: return
        val key = "restored_days_$uid"
        if (logPrefs.getBoolean(key, false)) return
        runCatching {
            val earliestLocalDay = listeningLog.since(0).minOfOrNull { it.playedAt }
                ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: LocalDate.MAX
            val out = ArrayList<com.watermelon.data.local.entity.ListeningLogEntity>()
            var offset = 0L
            while (true) {
                val page = client.postgrest.from("listen_days").select {
                    filter { eq("user_id", uid); lt("day", earliestLocalDay.toString()) }
                    order("day", Order.ASCENDING)
                    range(offset, offset + PAGE - 1)
                }.decodeList<DayRow>()
                page.forEach { out += it.toLogRows(zone) }
                if (page.size < PAGE || offset > 200_000) break
                offset += PAGE
            }
            out.chunked(500).forEach { listeningLog.insertAll(it) }
            logPrefs.edit().putBoolean(key, true).apply()
            Timber.i("Listening: restored ${out.size} plays from the database")
        }.onFailure { Timber.w(it, "Listening restore failed; will retry next time") }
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
    private data class DayRow(
        val day: String,
        val song_id: String,
        val title: String? = null,
        val artist: String? = null,
        val cover_url: String? = null,
        val plays: Int = 0,
        val ms_morning: Long = 0,
        val ms_afternoon: Long = 0,
        val ms_evening: Long = 0,
        val ms_night: Long = 0
    ) {
        /** One day's summary back to plays: per time of day, its share of the plays. */
        fun toLogRows(zone: ZoneId): List<com.watermelon.data.local.entity.ListeningLogEntity> {
            val date = runCatching { LocalDate.parse(day) }.getOrNull() ?: return emptyList()
            val parts = listOf(8 to ms_morning, 14 to ms_afternoon, 18 to ms_evening, 22 to ms_night).filter { it.second > 0 }
            val total = parts.sumOf { it.second }.coerceAtLeast(1)
            return parts.flatMap { (hour, ms) ->
                val n = (plays.coerceAtLeast(1) * ms / total).toInt().coerceAtLeast(1)
                (0 until n).map { i ->
                    com.watermelon.data.local.entity.ListeningLogEntity(
                        songId = song_id, title = title.orEmpty(), artist = artist.orEmpty(), coverUrl = cover_url,
                        listenedMs = ms / n,
                        playedAt = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli() + i * 11 * 60_000L,
                        synced = true
                    )
                }
            }
        }
    }

    private companion object {
        const val PAGE = 1000
    }
}
