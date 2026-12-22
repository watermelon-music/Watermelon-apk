package com.watermelon.data.repository

import com.watermelon.data.remote.youtube.NewPipeInitializer
import com.watermelon.data.remote.youtube.StreamInfoCache
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.Artist
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.TrackInsights
import com.watermelon.domain.repository.TrackInsightsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrackInsightsRepositoryImpl @Inject constructor(
    private val initializer: NewPipeInitializer,
    private val artistRepository: ArtistRepository
) : TrackInsightsRepository {

    private val cache = ConcurrentHashMap<String, TrackInsights>()
    private val youtube by lazy { ServiceList.YouTube }

    override fun cached(songId: String): TrackInsights? = cache[songId]

    override suspend fun load(song: Song): TrackInsights? = withContext(Dispatchers.IO) {
        cache[song.id]?.let { return@withContext it }
        try {
            initializer.ensureInitialized()
            val videoId = videoIdFor(song) ?: return@withContext null
            val info = StreamInfoCache.get(videoId)
                ?: StreamInfo.getInfo(youtube, "https://www.youtube.com/watch?v=$videoId").also { StreamInfoCache.put(videoId, it) }

            val upNext = UpNextFilter.filter(
                current = song.copy(title = info.name ?: song.title, artistName = info.uploaderName ?: song.artistName),
                candidates = info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toSong() }
            )

            val channelUrl = info.uploaderUrl
            val artist = channelUrl?.let { url ->
                artistRepository.getArtistDetails(url).getOrNull()
                    // "Artist - Topic" is YouTube's auto-generated music channel; show just the name.
                    ?.let { it.copy(name = it.name.removeSuffix(" - Topic")) }
                    ?: Artist(
                        id = url,
                        name = info.uploaderName.orEmpty().removeSuffix(" - Topic"),
                        bio = null,
                        imageUrl = info.uploaderAvatars.maxByOrNull { it.height }?.url,
                        subscriberCount = info.uploaderSubscriberCount.coerceAtLeast(0),
                        verified = info.isUploaderVerified
                    )
            }
            TrackInsights(artist, upNext).also { cache[song.id] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Track insights failed for ${song.title}")
            null
        }
    }

    /** The YouTube video behind [song]: its id, or a search match for Spotify-imported songs. */
    private fun videoIdFor(song: Song): String? {
        val url = song.audioUrl.orEmpty()
        if (url.startsWith(PlaylistLinks.YT_SEARCH_PREFIX)) {
            val handler = youtube.searchQHFactory.fromQuery(url.removePrefix(PlaylistLinks.YT_SEARCH_PREFIX), listOf("music_songs"), "")
            val match = SearchInfo.getInfo(youtube, handler).relatedItems.filterIsInstance<StreamInfoItem>().firstOrNull() ?: return null
            return videoIdOf(match.url)
        }
        return videoIdOf(url) ?: song.id.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
    }

    private fun videoIdOf(url: String): String? =
        Regex("""(?:v=|youtu\.be/|shorts/)([A-Za-z0-9_-]{11})""").find(url)?.groupValues?.get(1)

    private fun StreamInfoItem.toSong(): Song? {
        val id = videoIdOf(url) ?: return null
        return Song(
            id = id,
            title = name,
            artistId = uploaderUrl.orEmpty(),
            artistName = uploaderName?.removeSuffix(" - Topic") ?: "Unknown Artist",
            albumId = null,
            albumName = null,
            durationMs = if (duration > 0) duration * 1000L else 0L,
            coverUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            audioUrl = "https://www.youtube.com/watch?v=$id",
            genre = "",
            releaseDate = ""
        )
    }
}

/**
 * Keeps YouTube's "Up next" like YouTube Music / Spotify radio: different songs, not the same
 * song again as a remix, slowed/reverb, lo-fi, cover, karaoke… and not long mixes or shorts.
 */
object UpNextFilter {
    private val variantWords = listOf(
        "remix", "slowed", "reverb", "sped up", "speed up", "lofi", "lo-fi", "lo fi", "8d", "nightcore",
        "cover", "karaoke", "instrumental", "mashup", "reprise", "bass boosted", "ringtone", "status",
        "whatsapp", "jukebox", "nonstop", "non-stop", "unplugged", "female version", "male version"
    )

    fun filter(current: Song, candidates: List<Song>, max: Int = 20): List<Song> {
        val currentCore = core(current.title)
        val currentLower = current.title.lowercase()
        val seenCores = mutableSetOf(currentCore)
        val perArtist = mutableMapOf<String, Int>()
        return candidates.asSequence()
            .filter { it.id != current.id }
            .filter { it.durationMs == 0L || it.durationMs in 60_000L..600_000L } // songs, not shorts or hour-long mixes
            .filter { com.watermelon.domain.importer.MusicFilter.isMusic(it.title, it.durationMs) } // no podcasts, trailers, vlogs…
            .filter { c -> variantWords.none { w -> w in c.title.lowercase() && w !in currentLower } }
            .filter { c -> core(c.title).let { it.isNotEmpty() && seenCores.add(it) } } // drops other versions of this song
            .filter { c -> (perArtist.merge(c.artistName.lowercase(), 1, Int::plus) ?: 1) <= 2 }
            .take(max)
            .toList()
    }

    /** "Tum Hi Ho (Lyrics) | Aashiqui 2 - Arijit Singh" -> "tum hi ho" */
    private fun core(title: String): String =
        title.lowercase()
            .substringBefore('|')
            .replace(Regex("[(\\[][^)\\]]*[)\\]]"), "")
            .split(" - ", " – ").first()
            .replace(Regex("\\s+(ft|feat)\\.?\\s.*$"), "")
            .replace(Regex("[^\\p{L}\\p{N} ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
}
