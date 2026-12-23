package com.watermelon.data.remote.youtube

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.YtDlpMetadata
import com.watermelon.domain.repository.UrlExtractorRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class NewPipeUrlExtractorImpl @Inject constructor(
    private val initializer: NewPipeInitializer,
    private val okHttpClient: OkHttpClient,
    private val qualitySettings: com.watermelon.data.settings.StreamQualitySettings
) : UrlExtractorRepository {

    private val youtube by lazy { org.schabi.newpipe.extractor.ServiceList.YouTube }
    private val extractorMutex = Mutex()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
    }

    // Thread-safe in-memory cache for extracted stream URLs
    private val urlCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private val CACHE_TTL_MS = 10 * 60 * 1000L // 10 minutes (Google Video URLs expire fast)

    private fun getCachedUrl(key: String): String? {
        val entry = urlCache[key] ?: return null
        return if (System.currentTimeMillis() - entry.second < CACHE_TTL_MS) entry.first else null
    }

    private fun putCachedUrl(key: String, url: String) {
        urlCache[key] = url to System.currentTimeMillis()
    }

    override fun invalidateCache(sourceUrl: String) {
        // Imported songs ("ytsearch:title artist") are cached under the video they matched.
        val resolved = if (sourceUrl.startsWith(PlaylistLinks.YT_SEARCH_PREFIX)) {
            searchMatches[sourceUrl.removePrefix(PlaylistLinks.YT_SEARCH_PREFIX)] ?: return
        } else sourceUrl
        val videoId = extractVideoId(resolved) ?: return
        urlCache.keys.removeIf { it.substringBefore('#') == videoId }
        Timber.i("Invalidated cache for $videoId")
    }

    override fun videoIdFor(sourceUrl: String): String? {
        val resolved = if (sourceUrl.startsWith(PlaylistLinks.YT_SEARCH_PREFIX)) {
            searchMatches[sourceUrl.removePrefix(PlaylistLinks.YT_SEARCH_PREFIX)] ?: return null
        } else sourceUrl
        return extractVideoId(resolved)
    }

    override suspend fun extractMetadata(sourceUrl: String): Result<YtDlpMetadata> = withContext(Dispatchers.IO) {
        extractorMutex.withLock {
            initializer.ensureInitialized()
            runCatching {
                val request = YoutubeDLRequest(sourceUrl)
                request.addOption("--no-check-certificate")
                request.addOption("--no-warnings")
                request.addOption("--user-agent", USER_AGENT)
                request.addOption("--extractor-args", "youtube:player_client=android")
                val info = YoutubeDL.getInstance().getInfo(request)
                    ?: throw IllegalStateException("yt-dlp returned no metadata")
                YtDlpMetadata(
                    id = info.id ?: "",
                    title = info.title ?: "",
                    artist = info.uploader?.takeIf { it.isNotBlank() },
                    channel = info.uploader?.takeIf { it.isNotBlank() },
                    tags = emptyList(),
                    categories = emptyList(),
                    durationSec = runCatching { (info.duration as? Number)?.toLong() }.getOrNull(),
                    description = info.description
                )
            }
        }
    }

    // "ytsearch:<title artist>" -> YouTube video URL, so each imported song is searched only once.
    private val searchMatches = ConcurrentHashMap<String, String>()

    override suspend fun extractAudioUrl(sourceUrl: String): Result<String> = withContext(Dispatchers.IO) {
        initializer.ensureInitialized()
        val youTubeOff = com.watermelon.domain.config.KillSwitchConfig.current.value.disableYouTube
        val offMessage = "Songs from YouTube are paused right now. Downloads and radio still work."
        if (sourceUrl.startsWith(PlaylistLinks.YT_SEARCH_PREFIX)) {
            if (youTubeOff) return@withContext Result.failure(IllegalStateException(offMessage))
            val videoUrl = runCatching { resolveSearch(sourceUrl.removePrefix(PlaylistLinks.YT_SEARCH_PREFIX)) }
                .getOrElse { return@withContext Result.failure(it) }
            return@withContext extractAudioUrl(videoUrl)
        }
        var lastException: Throwable? = null

        // If it's already a direct audio file (non-YouTube), pass through
        if (sourceUrl.endsWith(".mp3", ignoreCase = true) ||
            sourceUrl.endsWith(".m4a", ignoreCase = true) ||
            sourceUrl.endsWith(".ogg", ignoreCase = true) ||
            sourceUrl.endsWith(".wav", ignoreCase = true) ||
            (!sourceUrl.contains("youtube") && !sourceUrl.contains("youtu.be"))
        ) {
            return@withContext Result.success(sourceUrl)
        }
        if (youTubeOff) return@withContext Result.failure(IllegalStateException(offMessage))

        val videoId = extractVideoId(sourceUrl)
            ?: return@withContext Result.failure(
                IllegalStateException("Could not extract video ID from $sourceUrl")
            )
        val quality = qualitySettings.effective()
        // Cached per quality, so changing the setting takes effect on the next song.
        val cacheKey = "$videoId#${quality.name}"

        val cached = getCachedUrl(cacheKey)
        if (cached != null) {
            Timber.i("Audio URL from cache: $cached")
            return@withContext Result.success(cached)
        }

        // 1. NewPipeExtractor — pure Kotlin/Java, typically ~1s.
        runCatching {
            val started = System.currentTimeMillis()
            val url = fetchNewPipeAudioUrl(sourceUrl, quality)
            putCachedUrl(cacheKey, url)
            Timber.i("Audio URL from NewPipe in ${System.currentTimeMillis() - started}ms")
            return@withContext Result.success(url)
        }.onFailure { e ->
            Timber.e(e, "NewPipeExtractor failed")
            lastException = e
        }

        // 2. Local yt-dlp (runs on the phone's own IP; slower because it starts Python).
        runCatching {
            val started = System.currentTimeMillis()
            val ytDlpUrl = fetchYtDlpAudioUrl(sourceUrl)
                ?: throw IllegalStateException("yt-dlp returned no audio URL")
            putCachedUrl(cacheKey, ytDlpUrl)
            Timber.i("Audio URL from yt-dlp in ${System.currentTimeMillis() - started}ms")
            return@withContext Result.success(ytDlpUrl)
        }.onFailure { e ->
            Timber.e(e, "yt-dlp failed")
            lastException = e
        }

        Result.failure(lastException ?: IllegalStateException("Extraction failed after all attempts"))
    }

    /** Best YouTube Music match for "title artist", searched on the phone. */
    private fun resolveSearch(query: String): String {
        searchMatches[query]?.let { return it }
        val handler = youtube.searchQHFactory.fromQuery(query, listOf("music_songs"), "")
        val match = org.schabi.newpipe.extractor.search.SearchInfo.getInfo(youtube, handler)
            .relatedItems.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
            .firstOrNull()
            ?: throw IllegalStateException("No YouTube match for \"$query\"")
        val videoId = extractVideoId(match.url)
            ?: throw IllegalStateException("Bad YouTube match for \"$query\": ${match.url}")
        val url = "https://www.youtube.com/watch?v=$videoId"
        searchMatches[query] = url
        Timber.i("Matched \"$query\" -> $url")
        return url
    }

    private fun fetchNewPipeAudioUrl(sourceUrl: String, quality: com.watermelon.domain.model.StreamQuality): String {
        val info = StreamInfo.getInfo(youtube, sourceUrl)
        extractVideoId(sourceUrl)?.let { StreamInfoCache.put(it, info) }
        val streams = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && !it.content.isNullOrBlank() }
        val best = com.watermelon.data.settings.StreamQualitySettings.pick(streams, quality)
            ?: throw IllegalStateException("No progressive audio stream available")
        Timber.i("Stream quality $quality -> itag ${best.itag} ${best.averageBitrate} kbps ${best.format}")
        return best.content
    }

    private val YOUTUBE_VIDEO_ID_REGEX = Regex(
        """(?:youtube\.com/(?:watch\?(?:[^&]*&)*v=|shorts/|live/|embed/|v/)|youtu\.be/)([a-zA-Z0-9_-]{11})"""
    )

    private fun extractVideoId(sourceUrl: String): String? {
        return YOUTUBE_VIDEO_ID_REGEX.find(sourceUrl)?.groupValues?.get(1)
    }

    private fun fetchYtDlpAudioUrl(sourceUrl: String): String? {
        return try {
            val request = YoutubeDLRequest(sourceUrl)
            request.addOption("-f", "bestaudio[abr<=192][ext=m4a]/bestaudio[abr<=192][ext=webm]/bestaudio[abr<=192]/bestaudio/best")
            request.addOption("--no-check-certificate")
            request.addOption("--no-warnings")
            request.addOption("--user-agent", USER_AGENT)
            request.addOption("--extractor-args", "youtube:player_client=android")
            Timber.d("yt-dlp extracting: $sourceUrl")
            val info = YoutubeDL.getInstance().getInfo(request)
            val url = info?.url?.takeIf { it.isNotBlank() }
            Timber.i("yt-dlp extracted URL length=${url?.length}, startsWith=${url?.take(60)}")
            url
        } catch (e: Exception) {
            Timber.e(e, "yt-dlp extraction failed")
            null
        }
    }
}
