package com.watermelon.data.listening

import android.content.Context
import com.watermelon.data.cloud.CloudClient
import com.watermelon.data.cloud.CloudSignedOutException
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's listening. The PHONE records every play first (listening_log). Every 6 hours (and
 * when stats or the Recap open) new plays and activity are uploaded to Watermelon's Cloudflare
 * backend, which keeps them per user and works out stats and the Recap. After a reinstall or on a
 * new phone the history is downloaded back once.
 */
@Singleton
class ListeningRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cloud: CloudClient,
    private val authRepository: AuthRepository,
    private val listeningLog: com.watermelon.data.local.dao.ListeningLogDao,
    private val artistRepository: ArtistRepository,
    private val profileStats: com.watermelon.domain.repository.ProfileStatsRepository,
    private val activity: ActivityLog
) {
    private val mutex = Mutex()
    private val imagePrefs = context.getSharedPreferences("artist_images", Context.MODE_PRIVATE)
    private val logPrefs = context.getSharedPreferences("listening_log", Context.MODE_PRIVATE)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** A random id for this install (not a hardware id), so two phones' plays never collide. */
    private val deviceId: String
        get() = logPrefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also {
            logPrefs.edit().putString(KEY_DEVICE, it).apply()
        }

    /** All plays on this phone since [since], oldest first (pieces of one play joined). */
    suspend fun plays(since: LocalDate): List<Play> = withContext(Dispatchers.IO) {
        mutex.withLock { restoreOnce() }
        localPlays(since.atStartOfDay(zone).toInstant().toEpochMilli())
    }

    /** [heardHere] = only plays heard on this phone, not the ones rebuilt from the cloud. */
    private suspend fun localPlays(fromMs: Long, heardHere: Boolean = false): List<Play> =
        ListeningStats.mergePieces(
            listeningLog.since(fromMs)
                .filter { !heardHere || !RestoredPlays.isRestored(it.playedAt) }
                .map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) }
        )

    /**
     * Sends plays and activity since the last upload (one day of overlap, since the latest play
     * may have grown). The server ignores repeats, so this is safe to call any time.
     */
    suspend fun upload(): Result<Int> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val uid = authRepository.getCurrentUserId() ?: return@runCatching 0
                restoreOnce()
                val key = "cloud_uploaded_at_$uid"
                val now = System.currentTimeMillis()
                val since = (logPrefs.getLong(key, 0L) - DAY_MS).coerceAtLeast(now - 89 * DAY_MS)
                // Rebuilt plays are already in the cloud: sending them back would count them twice.
                val plays = localPlays(since, heardHere = true)
                var sent = 0
                plays.chunked(1500).forEach { chunk ->
                    cloud.post("/v1/listen/upload", buildJsonObject {
                        put("device_id", deviceId)
                        put("plays", playsJson(chunk))
                        if (sent == 0) put("activity", activity.uploadJson())
                    })
                    sent += chunk.size
                }
                if (plays.isEmpty()) {
                    cloud.post("/v1/listen/upload", buildJsonObject {
                        put("device_id", deviceId); put("plays", JsonArray(emptyList())); put("activity", activity.uploadJson())
                    })
                }
                logPrefs.edit().putLong(key, now).apply()
                Timber.i("Cloud: uploaded $sent plays")
                sent
            }.onFailure { if (it !is CloudSignedOutException) Timber.w(it, "Cloud upload failed") }
        }
    }

    private fun playsJson(plays: List<Play>): JsonElement = buildJsonArray {
        plays.forEach { p ->
            val at = Instant.ofEpochMilli(p.playedAt).atZone(zone)
            add(buildJsonObject {
                put("played_at", Instant.ofEpochMilli(p.playedAt).toString())
                put("day", at.toLocalDate().toString())
                put("part", ListeningStats.dayPart(at.hour).ordinal)
                put("song_id", p.songId)
                put("title", p.title)
                put("artist", p.artist)
                p.coverUrl?.let { put("cover_url", it) }
                put("listened_ms", p.listenedMs)
                put("skipped", p.listenedMs < ListeningStats.MIN_PLAY_MS)
            })
        }
    }

    /**
     * Stats for any range, worked out by the cloud from everything uploaded (all phones, after
     * reinstalls) and by the phone from its own copy; the one with more listening is used. Stats and
     * the Recap both come from here, so they always agree. [monthly] = 12 month buckets (Recap), otherwise one bucket per day.
     */
    suspend fun summary(from: LocalDate, to: LocalDate, monthly: Boolean): ListeningSummary = withContext(Dispatchers.IO) {
        upload()
        val onPhone = ListeningStats.summarize(plays(from), from, to, zone, monthly)
        runCatching {
            // Not /v1/recap: that answer can be 6 hours old, so the year would show less than the week.
            val dto = cloud.json.decodeFromJsonElement(CloudSummary.serializer(), cloud.get("/v1/stats?from=$from&to=$to"))
            dto.toSummary(from, to, monthly)
        }.onFailure { if (it !is CloudSignedOutException) Timber.w(it, "Cloud stats failed; using this phone's copy") }
            .fold({ ListeningStats.bigger(it, onPhone) }, { onPhone })
            .let { if (monthly) ListeningStats.withAccountTotals(it, accountTotals(), zone = zone) else it }
    }

    /**
     * The year's Recap. The cloud makes it once and keeps it, so it stays the same on every device;
     * a copy is kept here for when there is no internet.
     */
    suspend fun recap(year: Int): ListeningSummary = withContext(Dispatchers.IO) {
        val from = LocalDate.of(year, 1, 1)
        val to = LocalDate.of(year, 12, 31)
        val key = "recap_${authRepository.getCurrentUserId()}_$year"
        fun read(text: String) = cloud.json.decodeFromString(CloudSummary.serializer(), text).toSummary(from, to, monthly = true)
        logPrefs.getString(key, null)?.let { kept -> runCatching { read(kept) }.getOrNull()?.let { return@withContext it } }
        upload()
        runCatching {
            val answer = cloud.get("/v1/recap?year=$year")
            if (!cloud.json.decodeFromJsonElement(CloudSummary.serializer(), answer).final) null
            else answer.toString().let { text -> read(text).also { logPrefs.edit().putString(key, text).apply() } }
        }.onFailure { if (it !is CloudSignedOutException) Timber.w(it, "Cloud Recap failed; using this phone's copy") }
            .getOrNull() ?: summary(from, to, monthly = true)
    }

    /** Every date with music on it. */
    suspend fun listenedDays(): Set<LocalDate> = withContext(Dispatchers.IO) {
        plays(LocalDate.of(1970, 1, 1)).filter { it.listenedMs >= ListeningStats.MIN_PLAY_MS }
            .mapTo(HashSet()) { Instant.ofEpochMilli(it.playedAt).atZone(zone).toLocalDate() }
    }

    /** The account's totals since it was made; the last known ones when offline. */
    private suspend fun accountTotals(): AccountTotals? {
        val key = "account_totals_${authRepository.getCurrentUserId() ?: return null}"
        profileStats.getProfileStats().getOrNull()?.let { p ->
            val since = p.memberSince ?: return null
            logPrefs.edit().putString(key, "${p.minutesListened.toInt()},${p.songsPlayed},${p.longestStreak},$since").apply()
        }
        return logPrefs.getString(key, null)?.split(',')?.let { (minutes, entries, streak, since) ->
            AccountTotals(minutes.toInt(), entries.toInt(), streak.toInt(), LocalDate.parse(since))
        }
    }

    /** After a reinstall / on a new phone: brings the cloud history back into the phone's log, once. */
    private suspend fun restoreOnce() {
        val uid = authRepository.getCurrentUserId() ?: return
        val key = "cloud_restored_$uid"
        if (logPrefs.getBoolean(key, false)) return
        runCatching {
            val earliestLocal = listeningLog.since(0).minOfOrNull { it.playedAt } ?: Long.MAX_VALUE
            val out = ArrayList<com.watermelon.data.local.entity.ListeningLogEntity>()
            var cursor: Int? = 0
            while (cursor != null) {
                val page = cloud.json.decodeFromJsonElement(ExportPage.serializer(), cloud.get("/v1/listen/export?cursor=$cursor"))
                page.rows.forEach { r -> r.toLogRows(zone).filter { it.playedAt < earliestLocal }.forEach(out::add) }
                cursor = page.next
                if (out.size > 300_000) break
            }
            // One transaction: a half-finished restore would look complete next time.
            listeningLog.insertAll(out)
            logPrefs.edit().putBoolean(key, true).apply()
            Timber.i("Cloud: restored ${out.size} plays")
        }.onFailure { if (it !is CloudSignedOutException) Timber.w(it, "Cloud restore failed; will retry") }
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
    private data class ExportPage(val rows: List<ExportRow> = emptyList(), val next: Int? = null)

    @Serializable
    private data class ExportRow(
        val k: String,
        val period: String,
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
        /** A day (or month) summary back into plays: per time of day, its share of the plays. */
        fun toLogRows(zone: ZoneId): List<com.watermelon.data.local.entity.ListeningLogEntity> {
            val date = runCatching { if (k == "m") LocalDate.parse("$period-15") else LocalDate.parse(period) }.getOrNull() ?: return emptyList()
            val parts = listOf(8 to ms_morning, 14 to ms_afternoon, 18 to ms_evening, 22 to ms_night).filter { it.second > 0 }
            val total = parts.sumOf { it.second }.coerceAtLeast(1)
            return parts.flatMap { (hour, ms) ->
                val n = (plays.coerceAtLeast(1) * ms / total).toInt().coerceIn(1, 500)
                (0 until n).map { i ->
                    com.watermelon.data.local.entity.ListeningLogEntity(
                        songId = song_id, title = title.orEmpty(), artist = artist.orEmpty(), coverUrl = cover_url,
                        listenedMs = ms / n,
                        playedAt = RestoredPlays.restoredTime(date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), i),
                        synced = true
                    )
                }
            }
        }
    }

    @Serializable
    private data class CloudSong(val song_id: String, val title: String = "", val artist: String = "", val cover_url: String? = null, val plays: Int = 0, val minutes: Int = 0)
    @Serializable
    private data class CloudArtist(val name: String, val cover_url: String? = null, val plays: Int = 0, val minutes: Int = 0, val songs: Int = 0)
    @Serializable
    private data class CloudDay(val day: String, val minutes: Int = 0, val plays: Int = 0)
    @Serializable
    private data class CloudBusiest(val day: String, val minutes: Int = 0)
    @Serializable
    private data class CloudFirst(val song_id: String, val title: String = "", val artist: String = "", val cover_url: String? = null, val at: String? = null)

    @Serializable
    private data class CloudSummary(
        val minutes: Int = 0,
        val plays: Int = 0,
        val unique_songs: Int = 0,
        val unique_artists: Int = 0,
        val active_days: Int = 0,
        val longest_streak: Int = 0,
        val top_songs: List<CloudSong> = emptyList(),
        val top_artists: List<CloudArtist> = emptyList(),
        val months: List<Int> = emptyList(),
        val days: List<CloudDay> = emptyList(),
        val day_part: String? = null,
        val day_part_share: Map<String, Int> = emptyMap(),
        val busiest_day: CloudBusiest? = null,
        val first_song: CloudFirst? = null,
        val top_five_artist_share: Int = 0,
        val discovery_share: Int = 0,
        /** Recap only: some listening is older than the song list. */
        val older: Boolean = false,
        /** Recap only: these numbers don't change any more. */
        val final: Boolean = false
    ) {
        fun toSummary(from: LocalDate, to: LocalDate, monthly: Boolean): ListeningSummary {
            fun part(s: String?) = when (s) {
                "morning" -> DayPart.MORNING; "afternoon" -> DayPart.AFTERNOON
                "evening" -> DayPart.EVENING; "night" -> DayPart.NIGHT; else -> null
            }
            val perDay = days.associate { it.day to it.minutes }
            val buckets = if (monthly) (0 until 12).map { months.getOrElse(it) { 0 } }
                else generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { perDay[it.toString()] ?: 0 }.toList()
            val first = first_song?.let { f ->
                Play(f.song_id, f.title, f.artist, f.cover_url, 0, f.at?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0)
            }
            return ListeningSummary(
                from = from, to = to, minutes = minutes, plays = plays, uniqueSongs = unique_songs, uniqueArtists = unique_artists,
                activeDays = active_days, longestStreak = longest_streak,
                topSongs = top_songs.map { RankedSong(it.song_id, it.title, it.artist, it.cover_url, it.plays, it.minutes) },
                topArtists = top_artists.map { RankedArtist(it.name, it.cover_url, it.plays, it.minutes, it.songs) },
                buckets = buckets,
                dayPart = part(day_part),
                dayPartShare = DayPart.values().associateWith { p -> day_part_share[p.name.lowercase()] ?: 0 },
                busiestDay = busiest_day?.let { runCatching { LocalDate.parse(it.day) }.getOrNull() },
                busiestDayMinutes = busiest_day?.minutes ?: 0,
                firstPlay = first,
                topFiveArtistShare = top_five_artist_share,
                discoveryShare = discovery_share,
                older = if (older) OlderListening(ListeningStats.songsFrom(first)) else null
            )
        }
    }

    private companion object {
        const val PAGE = 1000
        const val DAY_MS = 86_400_000L
        const val KEY_DEVICE = "device_id"
    }
}
