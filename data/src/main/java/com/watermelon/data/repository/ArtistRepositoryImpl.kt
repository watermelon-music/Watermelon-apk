package com.watermelon.data.repository

import com.watermelon.data.remote.supabase.model.ArtistRow
import com.watermelon.data.remote.supabase.model.ArtistSongRow
import com.watermelon.data.remote.youtube.NewPipeInitializer
import com.watermelon.domain.model.Artist
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.ArtistRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArtistRepositoryImpl @Inject constructor(
    private val initializer: NewPipeInitializer,
    private val client: SupabaseClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags,
    private val cloudCatalog: com.watermelon.data.cloud.CloudCatalog
) : ArtistRepository {

    private val youtube = ServiceList.YouTube

    // ── Supabase-first: Trending Artists from artists table ─────────────────
    override suspend fun getTrendingArtists(): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            if (cloudFlags.profileOnCloud()) {
                val all = cloudCatalog.artists().artists
                return@runCatching all.filter { it.verified && it.trending_rank != null }.sortedBy { it.trending_rank }.take(20)
                    .ifEmpty { all.filter { it.is_featured }.sortedByDescending { it.subscriber_count }.take(20) }
                    .map { it.toDomain() }
            }
            val rows = client.postgrest.from("artists")
                .select {
                    filter {
                        eq("verified", true)
                    }
                    order("trending_rank", Order.ASCENDING)
                    limit(30)
                }
                .decodeList<ArtistRow>()
                // Filter out artists with no ranking, take top 20
                .filter { it.trending_rank != null }
                .take(20)

            if (rows.isNotEmpty()) {
                rows.map { it.toDomain() }
            } else {
                // Fallback to featured artists if no ranked ones
                val featured = client.postgrest.from("artists")
                    .select {
                        filter { eq("is_featured", true) }
                        order("subscriber_count", Order.DESCENDING)
                        limit(20)
                    }
                    .decodeList<ArtistRow>()
                featured.map { it.toDomain() }
            }
        }.onFailure { e -> Timber.e(e, "getTrendingArtists from Supabase failed, falling back to YouTube") }
            .recoverCatching {
                // YouTube fallback
                searchArtists("trending music artists 2025").getOrThrow()
            }
    }

    // ── Supabase-first: Featured Artists from artists table ──────────────────
    override suspend fun getFeaturedArtists(): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            if (cloudFlags.profileOnCloud()) {
                return@runCatching cloudCatalog.artists().artists.filter { it.is_featured }
                    .sortedByDescending { it.subscriber_count }.take(10).map { it.toDomain() }
            }
            val rows = client.postgrest.from("artists")
                .select {
                    filter { eq("is_featured", true) }
                    order("subscriber_count", Order.DESCENDING)
                    limit(10)
                }
                .decodeList<ArtistRow>()
            rows.map { it.toDomain() }
        }.onFailure { e -> Timber.e(e, "getFeaturedArtists failed") }
    }

    // ── YouTube: Search artists ──────────────────────────────────────────────
    override suspend fun searchArtists(query: String): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            initializer.ensureInitialized()
            val queryHandler = youtube.getSearchQHFactory().fromQuery(query, listOf("channels"), "")
            val extractor = youtube.getSearchExtractor(queryHandler)
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<org.schabi.newpipe.extractor.channel.ChannelInfoItem>()
                .filter { isMusicChannel(it.name, it.description) }
                .map { item ->
                    val rawThumbnail = item.thumbnails?.firstOrNull()?.url ?: ""
                    val thumbnailUrl = upgradeThumbnailQuality(rawThumbnail)
                    Artist(
                        id = item.url,
                        name = item.name,
                        bio = item.description,
                        imageUrl = thumbnailUrl,
                        subscriberCount = item.subscriberCount,
                        verified = item.isVerified ?: false
                    )
                }
        }.onFailure { e -> Timber.e(e, "searchArtists failed for query=$query") }
    }

    override suspend fun getArtistDetails(channelUrl: String): Result<Artist> = withContext(Dispatchers.IO) {
        runCatching {
            initializer.ensureInitialized()
            val info = ChannelInfo.getInfo(youtube, channelUrl)
            Artist(
                id = channelUrl,
                name = info.name,
                bio = info.description,
                imageUrl = info.avatars.firstOrNull()?.url?.let { upgradeThumbnailQuality(it) },
                subscriberCount = info.subscriberCount,
                songCount = 0,
                verified = info.isVerified ?: false,
                bannerUrl = info.banners.firstOrNull()?.url
            )
        }.onFailure { e -> Timber.e(e, "getArtistDetails failed for channelUrl=$channelUrl") }
    }

    override suspend fun getArtistSongs(channelUrl: String): Result<List<Song>> = withContext(Dispatchers.IO) {
        // Try Supabase artist_songs first (using artist_id)
        runCatching {
            val onCloud = if (cloudFlags.profileOnCloud()) cloudCatalog.artists() else null
            val artistSongs = onCloud?.songs?.filter { it.artist_id == channelUrl }?.sortedBy { it.position }?.take(30) ?: client.postgrest.from("artist_songs")
                .select {
                    filter { eq("artist_id", channelUrl) }
                    order("position", Order.ASCENDING)
                    limit(30)
                }
                .decodeList<ArtistSongRow>()

            if (artistSongs.isNotEmpty()) {
                // Need the artist name — fetch artist row
                val artistRow = if (onCloud != null) onCloud.artists.firstOrNull { it.id == channelUrl } else runCatching {
                    client.postgrest.from("artists")
                        .select { filter { eq("id", channelUrl) } }
                        .decodeList<ArtistRow>()
                        .firstOrNull()
                }.getOrNull()
                val artistName = artistRow?.name ?: channelUrl

                artistSongs.map { row ->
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
                        coverUrl = coverUrl,
                        audioUrl = "https://www.youtube.com/watch?v=${row.song_id}",
                        genre = "",
                        releaseDate = ""
                    )
                }
            } else {
                throw IllegalStateException("No songs in Supabase, falling back to YouTube")
            }
        }.recoverCatching {
            // YouTube fallback
            initializer.ensureInitialized()
            val artistInfo = ChannelInfo.getInfo(youtube, channelUrl)
            val artistName = artistInfo.name
            val queryHandler = youtube.getSearchQHFactory().fromQuery("$artistName songs", listOf("videos"), "")
            val extractor = youtube.getSearchExtractor(queryHandler)
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                .map { item ->
                    val fullUrl = if (item.url.startsWith("http")) item.url else "https://youtube.com${item.url}"
                    val videoId = extractVideoId(fullUrl)
                    Song(
                        id = videoId,
                        title = item.name,
                        artistId = channelUrl,
                        artistName = artistName,
                        albumId = null,
                        albumName = null,
                        durationMs = if (item.duration > 0) item.duration * 1000L else 0L,
                        coverUrl = "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
                        audioUrl = fullUrl,
                        genre = null,
                        releaseDate = null
                    )
                }
        }.onFailure { e -> Timber.e(e, "getArtistSongs failed for channelUrl=$channelUrl") }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun ArtistRow.toDomain() = Artist(
        id = id,
        name = name,
        bio = bio,
        imageUrl = image_url?.let { upgradeThumbnailQuality(it) },
        bannerUrl = banner_url,
        genres = genres,
        subscriberCount = subscriber_count,
        songCount = song_count.toInt(),
        verified = verified,
        isFeatured = is_featured,
        trendingRank = trending_rank
    )

    /**
     * Upgrades image URLs to the highest possible quality:
     * - Google user content: replace size suffix with s720
     * - YouTube thumbnails: prefer maxresdefault over mqdefault/hqdefault
     */
    private fun upgradeThumbnailQuality(url: String): String {
        return when {
            url.contains("googleusercontent.com") ->
                url.replace(Regex("=s\\d+(-c)?"), "=s720\$1")
            url.contains("ytimg.com") && url.contains("mqdefault") ->
                url.replace("mqdefault", "maxresdefault")
            url.contains("ytimg.com") && url.contains("hqdefault") ->
                url.replace("hqdefault", "maxresdefault")
            url.contains("ytimg.com") && url.contains("sddefault") ->
                url.replace("sddefault", "maxresdefault")
            else -> url
        }
    }

    private fun extractVideoId(url: String): String {
        return when {
            url.contains("v=") -> url.substringAfter("v=").substringBefore("&")
            url.contains("youtu.be/") -> url.substringAfter("youtu.be/")
            else -> url.hashCode().toString()
        }
    }

    private fun isMusicChannel(name: String, description: String?): Boolean {
        val lower = (name + " " + (description ?: "")).lowercase()
        val blocked = listOf(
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
        return !blocked.any { lower.contains(it) }
    }
}
