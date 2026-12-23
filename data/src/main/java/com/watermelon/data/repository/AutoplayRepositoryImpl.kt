package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.local.dao.PlayHistoryDao
import com.watermelon.data.local.dao.SkipDao
import com.watermelon.data.local.dao.SongScoreDao
import com.watermelon.data.local.dao.TransitionDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.data.local.entity.PlayHistoryEntity
import com.watermelon.data.local.entity.SkipEntity
import com.watermelon.data.local.entity.TransitionEntity
import com.watermelon.domain.autoplay.AutoplayEngine
import com.watermelon.domain.autoplay.RecommendationEngine
import com.watermelon.domain.autoplay.RecommendationScorer
import com.watermelon.domain.autoplay.RecommendationWeights
import com.watermelon.domain.autoplay.ScoredSong
import com.watermelon.domain.autoplay.TransitionTracker
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.DailyMixRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import com.watermelon.domain.repository.UrlExtractorRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AutoplayRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val playHistoryDao: PlayHistoryDao,
    private val skipDao: SkipDao,
    private val transitionDao: TransitionDao,
    private val songScoreDao: SongScoreDao,
    private val catalogRepository: MusicCatalogRepository,
    private val urlExtractor: UrlExtractorRepository,
    private val userActionDao: UserActionDao,
    private val recommendationEngine: RecommendationEngine,
    private val dailyMixRepository: DailyMixRepository,
    private val trackInsights: com.watermelon.domain.repository.TrackInsightsRepository
) : AutoplayEngine, TransitionTracker, RecommendationScorer {

    companion object {
        private const val BATCH_SIZE = 20
        private const val REFILL_THRESHOLD = 10
        private const val PREFS_NAME = "watermelon_autoplay"
        private const val KEY_AUTOPLAY = "autoplay_enabled"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Internal recommendation cache. Songs are popped FIFO.
    private val recommendationCache = ArrayDeque<Song>()
    private var lastCurrentSongId: String? = null
    /** Guards the two above: songs change while an earlier lookup may still be running. */
    private val cacheMutex = kotlinx.coroutines.sync.Mutex()

    override fun isAutoplayEnabled(): Boolean = prefs.getBoolean(KEY_AUTOPLAY, true)

    override fun setAutoplayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTOPLAY, enabled).apply()
    }

    override suspend fun findNextSong(currentSong: Song, excludeIds: Set<String>): Song? {
        if (!isAutoplayEnabled()) return null

        // Filter out anything already in the player queue or recently played
        val recentHistory = playHistoryDao.getRecent().firstOrNull() ?: emptyList()
        val recentIds = recentHistory.map { it.songId }.toSet()
        val excludeSet = excludeIds + currentSong.id + recentIds

        // 1. YouTube's own "Up next" for this song (remixes/covers already filtered out),
        // 2. today's mix from yesterday's listening, 3. the search-based engine.
        // Every source must give music: no podcasts, trailers, interviews, vlogs, shorts or long mixes.
        fun Song.isMusic() = com.watermelon.domain.importer.MusicFilter.isMusic(title, durationMs)
        trackInsights.cached(currentSong.id)?.upNext?.firstOrNull { it.id !in excludeSet && it.isMusic() }?.let { return it }
        dailyMixRepository.pickNext(currentSong, excludeSet)?.takeIf { it.isMusic() }?.let { return it }

        return cacheMutex.withLock { pickFromCache(currentSong, excludeSet) }
    }

    private suspend fun pickFromCache(currentSong: Song, excludeSet: Set<String>): Song? {
        // Suggestions made for another song don't fit this one.
        if (lastCurrentSongId != currentSong.id) recommendationCache.clear()
        lastCurrentSongId = currentSong.id

        // Refill cache if running low
        if (recommendationCache.size < REFILL_THRESHOLD) {
            val fresh = recommendationEngine.generateQueue(
                currentSong = currentSong,
                excludeIds = excludeSet + recommendationCache.map { it.id }.toSet(),
                count = BATCH_SIZE
            )
            fresh.forEach { recommendationCache.addLast(it) }
        }

        // Pop the best available candidate that is not excluded
        while (recommendationCache.isNotEmpty()) {
            val candidate = recommendationCache.removeFirst()
            if (candidate.id !in excludeSet && com.watermelon.domain.importer.MusicFilter.isMusic(candidate.title, candidate.durationMs)) {
                return candidate
            }
        }

        return null
    }

    override suspend fun buildUpNext(currentSong: Song, excludeIds: Set<String>, count: Int): List<Song> {
        if (!isAutoplayEnabled() || count <= 0) return emptyList()
        fun Song.isMusic() = com.watermelon.domain.importer.MusicFilter.isMusic(title, durationMs)
        return kotlinx.coroutines.coroutineScope {
            // Every source at once; each gets up to 25 s (quality over speed, the song is still playing).
            val youtube = async {
                kotlinx.coroutines.withTimeoutOrNull(25_000) {
                    (trackInsights.cached(currentSong.id) ?: trackInsights.load(currentSong))?.upNext
                }.orEmpty()
            }
            val engine = async {
                kotlinx.coroutines.withTimeoutOrNull(25_000) {
                    runCatching { recommendationEngine.generateQueue(currentSong, excludeIds + currentSong.id, count = 30) }.getOrNull()
                }.orEmpty()
            }
            val history = runCatching { playHistoryDao.getRecent().first() }.getOrDefault(emptyList())
            val skips = runCatching { skipDao.getRecent().first() }.getOrDefault(emptyList())
            val liked = runCatching { userActionDao.getFavorites().first() }.getOrDefault(emptyList())
            val transitions = runCatching { transitionDao.getFrom(currentSong.id) }.getOrDefault(emptyList())

            // Songs played in the last ~50 plays are left out so the queue stays fresh.
            val exclude = excludeIds + currentSong.id + history.take(30).map { it.songId }
            val signals = UpNextRanker.Signals(
                transitions = transitions.associate { it.toSongId to it.count },
                likedIds = liked.map { it.songId }.toSet(),
                artistPlays = history.groupingBy { UpNextRanker.artistKey(it.songArtist) }.eachCount(),
                skippedIds = skips.map { it.songId }.toSet(),
                artistSkips = skips.groupingBy { UpNextRanker.artistKey(it.songArtist) }.eachCount()
            )
            val dailyMix = dailyMixRepository.dailyMix.value?.songs.orEmpty()
            UpNextRanker.rank(
                current = currentSong,
                youtubeUpNext = youtube.await().filter { it.isMusic() },
                engine = engine.await().filter { it.isMusic() },
                dailyMix = dailyMix.filter { it.isMusic() },
                signals = signals,
                exclude = exclude,
                count = count
            )
        }
    }

    override suspend fun recordPlayStart(song: Song, source: String) {
        playHistoryDao.insert(
            PlayHistoryEntity(
                songId = song.id,
                songTitle = song.title,
                songArtist = song.artistName,
                songCoverUrl = song.coverUrl,
                audioUrl = song.audioUrl,
                source = source,
                playedAt = System.currentTimeMillis()
            )
        )
    }

    override suspend fun recordPlayEnd(song: Song, durationMs: Long) {
        // Already handled by UserActionsRepository via recordRecentlyPlayed
    }

    override suspend fun recordSkip(song: Song, context: String) {
        skipDao.insert(
            SkipEntity(
                songId = song.id,
                songTitle = song.title,
                songArtist = song.artistName,
                skippedAt = System.currentTimeMillis(),
                context = context
            )
        )
    }

    override suspend fun recordTransition(fromSongId: String, toSongId: String) {
        val existing = transitionDao.getTransition(fromSongId, toSongId)
        if (existing != null) {
            transitionDao.update(
                existing.copy(
                    count = existing.count + 1,
                    lastTransitionAt = System.currentTimeMillis()
                )
            )
        } else {
            transitionDao.insert(
                TransitionEntity(
                    fromSongId = fromSongId,
                    toSongId = toSongId,
                    count = 1,
                    lastTransitionAt = System.currentTimeMillis()
                )
            )
        }
    }

    override suspend fun clearAll() {
        playHistoryDao.clearAll()
        skipDao.clearAll()
        transitionDao.clearAll()
        songScoreDao.clearAll()
        cacheMutex.withLock { recommendationCache.clear() }
    }

    // ------------------------------------------------------------------
    // RecommendationScorer (kept for backward compatibility; delegates)
    // ------------------------------------------------------------------

    override suspend fun score(
        candidate: Song,
        currentSong: Song?,
        weights: RecommendationWeights
    ): Double {
        if (currentSong == null) return 0.0
        val ranked = recommendationEngine.generateQueue(currentSong, setOf(currentSong.id), count = BATCH_SIZE)
        return ranked.find { it.id == candidate.id }?.let { 1.0 } ?: 0.0
    }

    override suspend fun rank(
        candidates: List<Song>,
        currentSong: Song?,
        weights: RecommendationWeights
    ): List<ScoredSong> {
        if (currentSong == null) return candidates.map { ScoredSong(it, 0.0) }
        val generated = recommendationEngine.generateQueue(currentSong, setOf(currentSong.id), count = BATCH_SIZE)
        val generatedIds = generated.map { it.id }.toSet()
        // Return scores for candidates that exist in generated; others get 0
        return candidates.map { song ->
            val score = if (song.id in generatedIds) 1.0 else 0.0
            ScoredSong(song, score)
        }.sortedByDescending { it.score }
    }
}
