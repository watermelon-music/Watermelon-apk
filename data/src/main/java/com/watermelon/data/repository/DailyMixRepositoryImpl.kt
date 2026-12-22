package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.local.dao.PlayHistoryDao
import com.watermelon.data.local.dao.SkipDao
import com.watermelon.data.local.entity.PlayHistoryEntity
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.DailyMix
import com.watermelon.domain.repository.DailyMixRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds the daily mix entirely on the phone, once per calendar day:
 *  1. deletes play history older than [KEEP_DAYS] days,
 *  2. reads yesterday's plays (or the day before, if yesterday was empty),
 *  3. ranks the user's top artists and repeated songs,
 *  4. finds more songs by those artists with the on-device YouTube search,
 *  5. saves the mix to a small JSON file in app storage.
 */
@Singleton
class DailyMixRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playHistoryDao: PlayHistoryDao,
    private val skipDao: SkipDao,
    private val catalogRepository: MusicCatalogRepository
) : DailyMixRepository {

    private companion object {
        const val FILE_NAME = "daily_mix.json"
        const val KEEP_DAYS = 2L
        const val TOP_ARTISTS = 3
        const val REPEATS = 5
        const val PER_ARTIST_SEARCH = 8
        const val MAX_PER_ARTIST = 4
        const val MIX_SIZE = 30
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val file get() = File(context.filesDir, FILE_NAME)
    private val mutex = Mutex()
    private val _dailyMix = MutableStateFlow<DailyMix?>(null)
    override val dailyMix: StateFlow<DailyMix?> = _dailyMix.asStateFlow()

    override suspend fun refreshIfDue() {
        try {
            withContext(Dispatchers.IO) {
                mutex.withLock { refreshLocked() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed rebuild just leaves yesterday's mix in place.
            Timber.w(e, "Daily mix refresh failed")
        }
    }

    private suspend fun refreshLocked() {
        if (_dailyMix.value == null) _dailyMix.value = readFile()

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun startOf(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()

        val pruned = playHistoryDao.deleteOlderThan(startOf(today.minusDays(KEEP_DAYS)))
        if (pruned > 0) Timber.i("Daily mix: pruned $pruned old history rows")

        if (_dailyMix.value?.forDate == today.toString()) return

        val (basedOn, plays) = listOf(today.minusDays(1), today.minusDays(2))
            .map { day -> day to playHistoryDao.getBetween(startOf(day), startOf(day.plusDays(1))) }
            .firstOrNull { it.second.isNotEmpty() }
            ?: return // No recent listening yet — keep whatever mix we have.

        val mix = build(today, basedOn, plays)
        writeFile(mix)
        _dailyMix.value = mix
        Timber.i("Daily mix built: ${mix.songs.size} songs from ${plays.size} plays on $basedOn")
    }

    private suspend fun build(today: LocalDate, basedOn: LocalDate, plays: List<PlayHistoryEntity>): DailyMix {
        val skipped = skipDao.getRecent().firstOrNull().orEmpty().map { it.songId }.toSet()

        // Group "DIVINE" and "DIVINE - Topic" together, but show the name as the user saw it.
        val displayName = plays.associate { cleanArtist(it.songArtist) to it.songArtist.substringBefore(" - Topic").trim() }
        val topArtists = plays
            .groupingBy { cleanArtist(it.songArtist) }
            .eachCount()
            .filterKeys { it.isNotBlank() }
            .entries.sortedByDescending { it.value }
            .take(TOP_ARTISTS)
            .map { displayName[it.key] ?: it.key }

        // Songs the user went back to yesterday lead the mix.
        val repeats = plays
            .groupBy { it.songId }
            .values.sortedByDescending { it.size }
            .take(REPEATS)
            .map { it.last().toSong() }

        val playedIds = plays.map { it.songId }.toSet()
        val discovered = topArtists.flatMap { artist ->
            catalogRepository.searchOnDevice("$artist songs")
                .filter { it.id !in playedIds }
                .take(PER_ARTIST_SEARCH)
        }

        val seenTitles = HashSet<String>()
        val perArtist = HashMap<String, Int>()
        val songs = (repeats + interleaveByArtist(discovered))
            .distinctBy { it.id }
            .filter { it.id !in skipped }
            .filter { com.watermelon.domain.importer.MusicFilter.isMusic(it.title, it.durationMs) }
            .filter { seenTitles.add(it.title.lowercase().take(24)) } // drop near-duplicate uploads
            .filter { perArtist.merge(cleanArtist(it.artistName), 1, Int::plus)!! <= MAX_PER_ARTIST }
            .take(MIX_SIZE)

        return DailyMix(
            forDate = today.toString(),
            basedOnDate = basedOn.toString(),
            playsAnalyzed = plays.size,
            topArtists = topArtists,
            songs = songs
        )
    }

    override suspend fun clear() {
        mutex.withLock {
            _dailyMix.value = null
            runCatching { file.delete() }
        }
    }

    override fun pickNext(currentSong: Song, excludeIds: Set<String>): Song? {
        val candidates = _dailyMix.value?.songs.orEmpty()
            .filter { it.id != currentSong.id && it.id !in excludeIds }
            .filter { com.watermelon.domain.importer.MusicFilter.isMusic(it.title, it.durationMs) }
        val artist = cleanArtist(currentSong.artistName)
        return candidates.firstOrNull { cleanArtist(it.artistName) == artist } ?: candidates.firstOrNull()
    }

    /** A, B, C, A, B, C… so the mix doesn't play one artist back to back. */
    private fun interleaveByArtist(songs: List<Song>): List<Song> {
        val queues = songs.groupBy { cleanArtist(it.artistName) }.values.map { ArrayDeque(it) }
        val out = ArrayList<Song>(songs.size)
        while (queues.any { it.isNotEmpty() }) {
            queues.forEach { q -> q.removeFirstOrNull()?.let(out::add) }
        }
        return out
    }

    /** "DIVINE - Topic" / "DIVINEVEVO" -> "divine", so uploads by the same artist group together. */
    private fun cleanArtist(name: String?): String =
        name.orEmpty().lowercase()
            .removeSuffix(" - topic")
            .removeSuffix("vevo")
            .removeSuffix(" official")
            .trim()

    private fun PlayHistoryEntity.toSong() = Song(
        id = songId,
        title = songTitle,
        artistId = "",
        artistName = songArtist,
        albumId = null,
        albumName = null,
        durationMs = 0L,
        coverUrl = songCoverUrl,
        audioUrl = audioUrl,
        genre = null,
        releaseDate = null
    )

    private fun readFile(): DailyMix? =
        runCatching { file.takeIf { it.exists() }?.readText()?.let { json.decodeFromString<DailyMix>(it) } }
            .onFailure { Timber.w(it, "Daily mix file unreadable, ignoring") }
            .getOrNull()

    /** Write to a temp file and rename, so a crash mid-write never leaves a corrupt mix. */
    private fun writeFile(mix: DailyMix) {
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.writeText(json.encodeToString(DailyMix.serializer(), mix))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
