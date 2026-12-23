package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.local.dao.CachedSongDao
import com.watermelon.data.local.entity.toCachedEntity
import com.watermelon.data.local.entity.toSong
import com.watermelon.data.remote.audius.AudiusRepository
import com.watermelon.data.remote.audius.model.AudiusTrack
import com.watermelon.data.remote.jamendo.JamendoRepository
import com.watermelon.data.remote.jamendo.model.JamendoTrack
import com.watermelon.data.remote.supabase.model.ArtistRow
import com.watermelon.data.remote.supabase.model.ArtistSongRow
import com.watermelon.data.remote.supabase.model.BroadcastRow
import com.watermelon.data.remote.watermelon.WatermelonRepository
import com.watermelon.data.remote.youtube.NewPipeInitializer
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.Broadcast
import com.watermelon.domain.repository.MusicCatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import timber.log.Timber
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicCatalogRepositoryImpl @Inject constructor(
    private val watermelonRepository: WatermelonRepository,
    private val jamendoRepository: JamendoRepository,
    private val audiusRepository: AudiusRepository,
    private val cachedSongDao: CachedSongDao,
    private val initializer: NewPipeInitializer,
    private val client: SupabaseClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags,
    private val cloudCatalog: com.watermelon.data.cloud.CloudCatalog,
    @ApplicationContext private val context: android.content.Context
) : MusicCatalogRepository {

    private val youtube by lazy { org.schabi.newpipe.extractor.ServiceList.YouTube }
    private val cacheTtlMs = 60 * 60 * 1000L // 1 hour for genre cache
    private val extractorMutex = Mutex()

    // Daily cache prefs
    private val prefs = context.getSharedPreferences("watermelon_daily_cache", Context.MODE_PRIVATE)

    // Country genre mappings — maps a country label to genre keywords that match Supabase `artists.genres`
    private val countryGenreMap = mapOf(
        "India"  to listOf("hindi", "bollywood", "desi", "punjabi", "tamil", "telugu", "kannada", "malayalam", "bengali", "bhojpuri", "marathi", "indian"),
        "USA"    to listOf("pop", "hip-hop", "hiphop", "hip hop", "r&b", "rnb", "country", "american", "trap", "rap"),
        "UK"     to listOf("brit", "uk", "grime", "drum and bass", "british", "dubstep", "garage"),
        "Korea"  to listOf("kpop", "k-pop", "korean", "k pop"),
        "Japan"  to listOf("jpop", "j-pop", "japanese", "j pop", "city pop", "anime"),
        "Global" to emptyList() // Global = top by play_count across all
    )

    // IST daily refresh boundary: 5:30 AM IST
    private fun getTodayRefreshKey(): String {
        val ist = TimeZone.getTimeZone("Asia/Kolkata")
        val now = Calendar.getInstance(ist)
        val refreshBoundary = Calendar.getInstance(ist).apply {
            set(Calendar.HOUR_OF_DAY, 5)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0)
        }
        // If current time < 5:30 AM, the "day" is still the previous day
        return if (now.before(refreshBoundary)) {
            val yesterday = Calendar.getInstance(ist).apply { add(Calendar.DAY_OF_YEAR, -1) }
            "%d-%d-%d".format(yesterday.get(Calendar.YEAR), yesterday.get(Calendar.MONTH), yesterday.get(Calendar.DAY_OF_MONTH))
        } else {
            "%d-%d-%d".format(now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH))
        }
    }

    private fun isDailyCacheValid(cacheKey: String): Boolean {
        val stored = prefs.getString("day_key_$cacheKey", null) ?: return false
        return stored == getTodayRefreshKey()
    }

    private fun markDailyCacheValid(cacheKey: String) {
        prefs.edit().putString("day_key_$cacheKey", getTodayRefreshKey()).apply()
    }

    // Block non-music content aggressively
    private val blockedKeywords = listOf(
        "xxx", "porn", "sex", "nude", "naked", "adult", "erotic", "stripper",
        "blowjob", "anal", "milf", "onlyfans", "camgirl", "webcam", "sexual", "fetish",
        "twerk", "nipple", "orgasm", "masturbation", "cum", "dick", "pussy", "cock",
        "penis", "vagina", "slut", "whore", "bitch", "bikini", "lingerie",
        "uncensored", "leaked", "nsfw", "hentai", "jav", "porntube", "redtube", "xvideos",
        "pornhub", "brazzers", "only fans", "fans only", "sex tape", "sex video",
        "hot girl", "sexy girl", "sexy dance", "topless", "bottomless",
        "breaking news", "live news", "news update", "press conference", "live stream",
        "breaking", "headline", "ticker", "debate", "election", "politics", "political",
        "government", "minister", "prime minister", "president", "parliament",
        "senate", "congress", "republican", "democrat",
        "cricket", "ipl", "world cup", "match highlights", "india vs", "pakistan vs",
        "football", "soccer", "nba", "nfl", "basketball", "tennis", "wrestling", "ufc",
        "mma", "boxing", "goal", "score", "tournament", "fixture", "man of the match",
        "live commentary", "sports news",
        "full movie", "hd movie", "movie trailer", "full film", "cinema", "netflix",
        "movie review", "trailer reaction", "scene", "clip", "tv show", "web series",
        "episode", "season", "sitcom", "drama", "anime episode", "cartoon episode",
        "gameplay", "walkthrough", "playthrough", "gaming", "speedrun",
        "gta", "fortnite", "minecraft", "call of duty", "cod", "pubg", "free fire",
        "valorant", "among us", "roblox", "boss fight", "no commentary", "indie game",
        "mobile game", "android gameplay", "ios gameplay", "game music video", "gmv",
        "vlog", "unboxing", "tutorial", "how to", "diy", "makeup tutorial", "cooking",
        "recipe", "fitness", "workout", "gym", "yoga", "meditation", "prank", "challenge",
        "reaction", "review", "asmr", "mukbang", "q and a",
        "bhajan", "kirtan", "aarti", "puja", "prayer", "sermon", "preach", "quran",
        "bible", "gospel", "worship", "devotional", "hymn", "chanting", "mantra",
        "podcast", "audiobook", "full audiobook", "audio book", "talk show", "interview",
        "speech", "lecture", "ted talk", "motivational", "comedy special", "standup",
        "whatsapp status", "tiktok", "shorts compilation", "reels compilation",
        "compilation", "funny moments", "fail compilation", "try not to laugh", "meme"
    )

    private fun isMusicContent(title: String, durationSec: Long = 0): Boolean {
        val lower = title.lowercase()
        val hasBlocked = blockedKeywords.any { lower.contains(it.lowercase()) }
        if (hasBlocked) return false
        if (durationSec > 0) {
            if (durationSec < 45) return false
            if (durationSec > 600) return false
        }
        return true
    }

    // ── Country Trending (Supabase artist_songs, daily cached) ──────────────
    override fun getTrendingByCountry(country: String): Flow<List<Song>> = flow {
        val cacheKey = "country_$country"

        // Emit cached from Room first for instant display
        val cached = cachedSongDao.getSearchResults(cacheKey).firstOrNull() ?: emptyList()
        if (cached.isNotEmpty()) {
            emit(cached.map { it.toSong() })
            // If daily cache is still valid, stop here — no network call needed
            if (isDailyCacheValid(cacheKey)) return@flow
        }

        val fresh = withContext(Dispatchers.IO) {
            fetchCountryTrendingFromSupabase(country)
        }

        if (fresh.isNotEmpty()) {
            cachedSongDao.clearSearchResults(cacheKey)
            cachedSongDao.insertAll(fresh.map { it.toCachedEntity("country_trending", cacheKey) })
            markDailyCacheValid(cacheKey)
            emit(fresh)
        } else if (cached.isEmpty()) {
            // No supabase data and no cache: fallback to YouTube search
            val fallback = withContext(Dispatchers.IO) {
                val query = when (country) {
                    "India"  -> "bollywood trending songs 2025"
                    "USA"    -> "us billboard top songs 2025"
                    "UK"     -> "uk top charts songs 2025"
                    "Korea"  -> "kpop trending songs 2025"
                    "Japan"  -> "jpop trending songs 2025"
                    "Global" -> "global trending music hits 2025"
                    else     -> "trending music 2025"
                }
                runCatching { fetchSearchFromYouTube(query) }.getOrNull() ?: emptyList()
            }
            if (fallback.isNotEmpty()) {
                cachedSongDao.clearSearchResults(cacheKey)
                cachedSongDao.insertAll(fallback.map { it.toCachedEntity("country_trending", cacheKey) })
                emit(fallback)
            }
        }
    }

    private suspend fun fetchCountryTrendingFromSupabase(country: String): List<Song> {
        return runCatching {
            val genreKeywords = countryGenreMap[country] ?: emptyList()

            // Fetch artists that match the country's genres
            val onCloud = if (cloudFlags.profileOnCloud()) cloudCatalog.artists() else null
            val artistRows = if (country == "Global" || genreKeywords.isEmpty()) {
                // Global: top verified artists by trending_rank
                onCloud?.artists?.filter { it.verified }?.sortedBy { it.trending_rank ?: Int.MAX_VALUE }?.take(15) ?: client.postgrest.from("artists")
                    .select {
                        filter { eq("verified", true) }
                        order("trending_rank", Order.ASCENDING)
                        limit(15)
                    }
                    .decodeList<ArtistRow>()
            } else {
                // Fetch all verified artists and filter by genre client-side
                // (Supabase ARRAY contains filtering via overlaps/contains)
                (onCloud?.artists?.filter { it.verified }?.sortedByDescending { it.subscriber_count } ?: client.postgrest.from("artists")
                    .select {
                        filter { eq("verified", true) }
                        order("subscriber_count", Order.DESCENDING)
                        limit(50)
                    }
                    .decodeList<ArtistRow>())
                    .filter { artist ->
                        val artistGenres = artist.genres.map { it.lowercase() }
                        genreKeywords.any { keyword ->
                            artistGenres.any { it.contains(keyword) }
                        }
                    }
                    .take(15)
            }

            if (artistRows.isEmpty()) return@runCatching emptyList()

            val artistIds = artistRows.map { it.id }
            val artistNameMap = artistRows.associate { it.id to it.name }

            // Fetch songs for these artists — filter client-side since isIn may not be available
            // Fetch a broader set ordered by play_count and filter to our artists
            val songRows = (onCloud?.songs?.sortedByDescending { it.play_count } ?: client.postgrest.from("artist_songs")
                .select {
                    order("play_count", Order.DESCENDING)
                    limit(200)
                }
                .decodeList<ArtistSongRow>())
                .filter { it.artist_id in artistIds }
                .take(30)

            songRows.map { row ->
                val artistName = artistNameMap[row.artist_id] ?: row.artist_id
                val coverUrl = row.cover_url?.takeIf { it.isNotBlank() }
                    ?: "https://i.ytimg.com/vi/${row.song_id}/maxresdefault.jpg"
                Song(
                    id = row.song_id,
                    title = row.title,
                    artistId = row.artist_id,
                    artistName = artistName,
                    albumId = null,
                    albumName = null,
                    durationMs = row.duration_ms,
                    coverUrl = upgradeImageUrl(coverUrl),
                    audioUrl = "https://www.youtube.com/watch?v=${row.song_id}",
                    genre = "",
                    releaseDate = ""
                )
            }
        }.getOrElse {
            Timber.e(it, "fetchCountryTrendingFromSupabase failed for country=$country")
            emptyList()
        }
    }

    // ── Trending Music (daily cached via Room) ───────────────────────────────
    override fun getTrendingMusic(): Flow<List<Song>> = flow {
        val cacheKey = "trending_global"
        val cached = cachedSongDao.getSearchResults(cacheKey).firstOrNull() ?: emptyList()
        if (cached.isNotEmpty()) {
            emit(cached.map { it.toSong() })
            if (isDailyCacheValid(cacheKey)) return@flow
        }

        val fresh = withContext(Dispatchers.IO) {
            runCatching { fetchSearchFromYouTube("latest billboard trending music hits 2026") }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching { fetchTrendingFromYouTube() }.getOrNull()
                ?: emptyList()
        }

        if (fresh.isNotEmpty()) {
            cachedSongDao.clearSearchResults(cacheKey)
            cachedSongDao.insertAll(fresh.map { it.toCachedEntity("search", cacheKey) })
            markDailyCacheValid(cacheKey)
            emit(fresh)
        }
    }

    override fun getSongsByGenre(genre: String): Flow<List<Song>> {
        val query = when (genre.lowercase()) {
            "bollywood"  -> "bollywood trending songs"
            "hollywood"  -> "english trending songs"
            "pop"        -> "pop music trending"
            "rock"       -> "rock music"
            "jazz"       -> "jazz music"
            "classical"  -> "classical music"
            "hiphop"     -> "hip hop music"
            "electronic" -> "electronic music"
            else         -> "$genre music"
        }
        return search(query)
    }

    override fun search(query: String): Flow<List<Song>> = flow {
        if (query.isBlank()) {
            emit(emptyList())
            return@flow
        }

        val cached = cachedSongDao.getSearchResults(query).firstOrNull() ?: emptyList()
        if (cached.isNotEmpty()) {
            emit(cached.map { it.toSong() })
        }

        val off = com.watermelon.domain.config.KillSwitchConfig.current.value
        val fresh = withContext(Dispatchers.IO) {
            runCatching { fetchSearchFromYouTube(query) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching { watermelonRepository.search(query) }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                ?: (if (off.disableJamendo) null else runCatching { jamendoRepository.searchTracks(query, limit = 20) }.getOrNull())
                    ?.takeIf { it.isNotEmpty() }
                    ?.map { it.toSong() }
                ?: (if (off.disableAudius) null else runCatching { audiusRepository.searchTracks(query) }.getOrNull())
                    ?.takeIf { it.isNotEmpty() }
                    ?.map { it.toSong() }
        }

        if (fresh != null) {
            cachedSongDao.clearSearchResults(query)
            cachedSongDao.insertAll(fresh.map { it.toCachedEntity("search", query) })
            emit(fresh)
        } else {
            emit(emptyList())
        }
    }

    // ── Image quality upgrade ────────────────────────────────────────────────
    private fun upgradeImageUrl(url: String): String {
        return when {
            url.contains("googleusercontent.com") ->
                url.replace(Regex("=s\\d+(-c)?"), "=s720\$1")
            url.contains("ytimg.com") && (url.contains("mqdefault") || url.contains("hqdefault") || url.contains("sddefault")) ->
                url.replace(Regex("(mqdefault|hqdefault|sddefault)"), "maxresdefault")
            url.contains("i.scdn.co") -> // Spotify CDN
                url.replace(Regex("/image/\\w+"), "/image/ab67616d0000b273${url.substringAfterLast("/")}")
                    .ifEmpty { url }
            else -> url
        }
    }

    private fun JamendoTrack.toSong(): Song {
        return Song(
            id = id,
            title = name,
            artistId = artist_id,
            artistName = artist_name,
            albumId = album_id,
            albumName = album_name,
            durationMs = duration * 1000L,
            coverUrl = upgradeImageUrl(image.takeIf { it.isNotBlank() } ?: album_image),
            audioUrl = audio,
            genre = musicinfo?.tags?.genres?.firstOrNull() ?: "",
            releaseDate = releasedate
        )
    }

    private fun com.watermelon.data.remote.audius.model.AudiusTrack.toSong(): Song {
        val artworkUrl = artwork?._480x480?.takeIf { it.isNotBlank() }
            ?: artwork?._150x150?.takeIf { it.isNotBlank() }
            ?: ""
        return Song(
            id = id,
            title = title,
            artistId = user.id,
            artistName = user.name,
            albumId = null,
            albumName = null,
            durationMs = duration * 1000L,
            coverUrl = upgradeImageUrl(artworkUrl),
            audioUrl = "https://discoveryprovider.audius.co/v1/tracks/$id/stream",
            genre = "",
            releaseDate = ""
        )
    }

    private suspend fun fetchTrendingFromYouTube(): List<Song> = withContext(Dispatchers.IO) {
        extractorMutex.withLock {
            initializer.ensureInitialized()
            val kioskList = youtube.getKioskList()
            val extractor = try {
                kioskList.getExtractorById("trending_music", null)
            } catch (_: Exception) {
                kioskList.getExtractorById("Trending", null)
            }
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                .filter { isMusicContent(it.name, it.duration) }
                .take(20)
                .map { it.toSong() }
        }
    }

    override suspend fun searchOnDevice(query: String): List<Song> =
        runCatching { fetchSearchFromYouTube(query) }.getOrDefault(emptyList())

    private suspend fun fetchSearchFromYouTube(query: String): List<Song> = withContext(Dispatchers.IO) {
        if (com.watermelon.domain.config.KillSwitchConfig.current.value.disableYouTube) return@withContext emptyList()
        extractorMutex.withLock {
            initializer.ensureInitialized()
            val queryHandler = youtube.getSearchQHFactory().fromQuery(
                query, listOf("music_songs"), ""
            )
            val extractor = youtube.getSearchExtractor(queryHandler)
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                .filter { isMusicContent(it.name, it.duration) }
                .take(20)
                .map { it.toSong() }
        }
    }

    private fun StreamInfoItem.toSong(): Song {
        val fullUrl = if (url.startsWith("http")) url else "https://www.youtube.com$url"
        val videoId = extractVideoId(fullUrl)
        val thumbUrl = upgradeImageUrl("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
        return Song(
            id = videoId,
            title = name,
            artistId = uploaderName?.hashCode()?.toString() ?: videoId,
            artistName = uploaderName ?: "Unknown Artist",
            albumId = null,
            albumName = null,
            durationMs = if (duration > 0) (duration * 1000L) else 0L,
            coverUrl = thumbUrl,
            audioUrl = fullUrl,
            genre = "",
            releaseDate = ""
        )
    }

    private fun extractVideoId(url: String): String {
        return when {
            url.contains("v=") -> url.substringAfter("v=").substringBefore("&")
            url.contains("youtu.be/") -> url.substringAfter("youtu.be/")
            else -> url.hashCode().toString()
        }
    }

    override fun getActiveBroadcasts(): Flow<List<Broadcast>> = flow {
        val result = runCatching {
            val rows = if (cloudFlags.profileOnCloud()) cloudCatalog.config().broadcasts else client.postgrest.from("broadcasts")
                .select { filter { eq("active", true) } }
                .decodeList<BroadcastRow>()
            rows.map {
                Broadcast(
                    id = it.id.toLong(),
                    message = it.message,
                    sender = it.sender,
                    active = it.active,
                    createdAt = it.created_at ?: ""
                )
            }
        }.getOrElse {
            Timber.e(it, "getActiveBroadcasts failed")
            emptyList()
        }
        emit(result)
    }
}
