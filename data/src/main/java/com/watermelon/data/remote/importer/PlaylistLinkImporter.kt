package com.watermelon.data.remote.importer

import com.watermelon.data.remote.youtube.NewPipeInitializer
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.PlaylistSource
import com.watermelon.domain.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import javax.inject.Inject
import javax.inject.Singleton

/** A playlist read from an external link, before it is saved to the user's library. */
data class ImportedPlaylist(
    val name: String,
    val description: String?,
    val coverUrl: String?,
    val songs: List<Song>,
    val source: PlaylistSource,
    val sourceUrl: String,
    /** Podcasts, trailers, vlogs, shorts, long mixes… left out because they aren't songs. */
    val skippedNonMusic: Int = 0
)

/**
 * Reads playlists from YouTube / YouTube Music / Spotify links on the phone — no Watermelon
 * server and no API keys.
 *
 * Spotify is read from its public embed page (the same data the "embed player" widget uses),
 * which lists up to 100 tracks. Spotify songs are stored with a [PlaylistLinks.YT_SEARCH_PREFIX]
 * audioUrl and matched to a YouTube video when played, so importing stays instant.
 */
@Singleton
class PlaylistLinkImporter @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val initializer: NewPipeInitializer
) {
    private companion object {
        const val MAX_SONGS = 1000
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
        val NEXT_DATA = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun import(link: String): Result<ImportedPlaylist> = withContext(Dispatchers.IO) {
        runCatching {
            val resolved = if (PlaylistLinks.isSpotifyShortLink(link)) resolveRedirect(link) else link
            PlaylistLinks.spotifyTarget(resolved)?.let { (type, id) ->
                return@runCatching fetchSpotify(type, id).copy(sourceUrl = "https://open.spotify.com/$type/$id")
            }
            PlaylistLinks.jioSaavnTarget(resolved)?.let { (type, token) ->
                return@runCatching fetchJioSaavn(type, token, resolved.substringBefore('?'))
            }
            PlaylistLinks.youTubePlaylistId(resolved)?.let { id ->
                return@runCatching fetchYouTube(id, isMusic = resolved.contains("music.youtube.com"))
            }
            throw IllegalArgumentException("Paste a YouTube, YouTube Music, Spotify or JioSaavn playlist link")
        }
    }

    // ── YouTube ─────────────────────────────────────────────────────────────

    fun fetchYouTube(listId: String, isMusic: Boolean = false): ImportedPlaylist {
        val info = fetchYouTubeInfo("https://www.youtube.com/playlist?list=$listId")
        val source = if (isMusic) PlaylistSource.YTMUSIC else PlaylistSource.YOUTUBE
        val origin = "Imported from ${source.label}"
        return ImportedPlaylist(
            name = info.first.name ?: "${source.label} playlist",
            description = info.first.uploaderName?.removeSuffix(" - Topic")?.let { "$origin · $it" } ?: origin,
            coverUrl = info.second.firstOrNull()?.coverUrl,
            songs = info.second,
            source = source,
            skippedNonMusic = info.third,
            sourceUrl = if (isMusic) "https://music.youtube.com/playlist?list=$listId" else "https://www.youtube.com/playlist?list=$listId"
        )
    }

    /** Fetches every page of a YouTube playlist (up to [MAX_SONGS]), not just the first ~100. */
    fun fetchYouTubeSongs(playlistUrl: String): List<Song> = fetchYouTubeInfo(playlistUrl).second

    /** The playlist, its songs, and how many non-music items were left out. */
    private fun fetchYouTubeInfo(playlistUrl: String): Triple<PlaylistInfo, List<Song>, Int> {
        initializer.ensureInitialized()
        val youtube = ServiceList.YouTube
        val info = PlaylistInfo.getInfo(youtube, playlistUrl)
        val items = info.relatedItems.toMutableList()
        var next = info.nextPage
        while (next != null && items.size < MAX_SONGS) {
            val page = PlaylistInfo.getMoreItems(youtube, playlistUrl, next)
            items += page.items
            next = page.nextPage
        }
        val all = items.filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toSong() }
            .distinctBy { it.id }
        val songs = all.filter { com.watermelon.domain.importer.MusicFilter.isMusic(it.title, it.durationMs) }
        if (all.size != songs.size) {
            timber.log.Timber.i("Import: skipped ${all.size - songs.size} of ${all.size} items that aren't songs")
        }
        return Triple(info, songs.take(MAX_SONGS), all.size - songs.size)
    }

    private fun StreamInfoItem.toSong(): Song? {
        val full = if (url.startsWith("http")) url else "https://www.youtube.com$url"
        val videoId = Regex("""(?:v=|youtu\.be/|shorts/)([A-Za-z0-9_-]{11})""").find(full)?.groupValues?.get(1) ?: return null
        return Song(
            id = videoId,
            title = name,
            artistId = uploaderName?.hashCode()?.toString() ?: videoId,
            artistName = uploaderName?.removeSuffix(" - Topic") ?: "Unknown Artist",
            albumId = null,
            albumName = null,
            durationMs = if (duration > 0) duration * 1000L else 0L,
            coverUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            audioUrl = "https://www.youtube.com/watch?v=$videoId",
            genre = "",
            releaseDate = ""
        )
    }

    // ── JioSaavn ────────────────────────────────────────────────────────────

    /**
     * Reads a JioSaavn playlist / album / song through the public web API its own site uses
     * (no key). Songs play via a YouTube match, like Spotify imports.
     */
    private fun fetchJioSaavn(type: String, token: String, link: String): ImportedPlaylist {
        fun page(p: Int): JsonObject {
            val url = "https://www.jiosaavn.com/api.php?__call=webapi.get&token=$token&type=$type" +
                "&p=$p&n=100&includeMetaTags=0&ctx=web6dot0&api_version=4&_format=json&_marker=0"
            return json.parseToJsonElement(get(url)).jsonObject
        }
        val first = page(1)
        val items = mutableListOf<JsonObject>()
        if (type == "song") {
            (first["songs"] as? JsonArray).orEmpty().forEach { items += it.jsonObject }
        } else {
            (first["list"] as? JsonArray).orEmpty().forEach { items += it.jsonObject }
            val total = first.string("list_count")?.toIntOrNull() ?: items.size
            var p = 2
            while (items.size < total && items.size < MAX_SONGS && p <= 20) {
                val more = (page(p)["list"] as? JsonArray).orEmpty()
                if (more.isEmpty()) break
                more.forEach { items += it.jsonObject }
                p++
            }
        }
        val music = items.filter { it.string("type") == null || it.string("type") == "song" }
        val songs = music.mapNotNull { s ->
            val id = s.string("id") ?: return@mapNotNull null
            val title = s.string("title")?.htmlDecoded() ?: return@mapNotNull null
            val info = s["more_info"] as? JsonObject
            val artists = (info?.path("artistMap", "primary_artists") as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.string("name")?.htmlDecoded() }
                .orEmpty()
                .ifEmpty { listOfNotNull(s.string("subtitle")?.substringBefore(" - ")?.htmlDecoded()) }
            val artist = artists.joinToString(", ")
            Song(
                id = "js_$id",
                title = title,
                artistId = artist,
                artistName = artist.ifBlank { "Unknown Artist" },
                albumId = null,
                albumName = (info?.get("album") as? kotlinx.serialization.json.JsonPrimitive)?.content?.htmlDecoded(),
                durationMs = (info?.string("duration")?.toLongOrNull() ?: 0L) * 1000L,
                coverUrl = s.string("image")?.replace("150x150", "500x500"),
                audioUrl = PlaylistLinks.YT_SEARCH_PREFIX + "$title $artist".trim(),
                genre = "",
                releaseDate = ""
            )
        }.distinctBy { it.id }.take(MAX_SONGS)
        if (songs.isEmpty()) throw IllegalStateException("No songs found in this JioSaavn $type")
        val name = (if (type == "song") songs.first().title else first.string("title")?.htmlDecoded()) ?: "JioSaavn $type"
        val by = first.string("subtitle")?.htmlDecoded()?.takeIf { it.isNotBlank() && type == "album" }
        return ImportedPlaylist(
            name = name,
            description = by?.let { "Imported from JioSaavn · $it" } ?: "Imported from JioSaavn",
            coverUrl = first.string("image")?.replace("150x150", "500x500") ?: songs.first().coverUrl,
            songs = songs,
            source = PlaylistSource.JIOSAAVN,
            sourceUrl = link,
            skippedNonMusic = items.size - music.size
        )
    }

    private fun String.htmlDecoded(): String =
        replace("&quot;", "\"").replace("&#039;", "'").replace("&apos;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    // ── Spotify ─────────────────────────────────────────────────────────────

    private suspend fun fetchSpotify(type: String, id: String): ImportedPlaylist {
        val html = get("https://open.spotify.com/embed/$type/$id")
        val data = NEXT_DATA.find(html)?.groupValues?.get(1)
            ?: throw IllegalStateException("Spotify page format changed; can't read this $type")
        val entity = json.parseToJsonElement(data)
            .path("props", "pageProps", "state", "data", "entity")?.jsonObject
            ?: throw IllegalStateException("This Spotify $type is private or unavailable")

        val name = entity.string("name") ?: entity.string("title") ?: "Spotify $type"
        val cover = (entity["coverArt"] ?: entity["visualIdentity"]?.jsonObject?.get("image"))
            ?.path("sources")?.jsonArray?.firstOrNull()?.jsonObject?.string("url")

        val tracks: List<JsonObject> = when (type) {
            "track" -> listOf(entity)
            else -> (entity["trackList"] as? JsonArray).orEmpty().map { it.jsonObject }
        }
        // Spotify playlists can hold podcast episodes; only tracks are music.
        val musicTracks = tracks.filter { t -> t.string("uri")?.contains(":episode:") != true }
        val skipped = tracks.size - musicTracks.size
        val songs = musicTracks.mapNotNull { t ->
            val trackId = t.string("uri")?.substringAfterLast(':') ?: t.string("id") ?: return@mapNotNull null
            val title = t.string("title") ?: t.string("name") ?: return@mapNotNull null
            val artist = (t.string("subtitle")
                ?: (t["artists"] as? JsonArray)?.joinToString(", ") { it.jsonObject.string("name").orEmpty() })
                .orEmpty().replace(' ', ' ').trim()
            Song(
                id = "sp_$trackId",
                title = title,
                artistId = artist,
                artistName = artist.ifBlank { "Unknown Artist" },
                albumId = null,
                albumName = if (type == "album") name else null,
                durationMs = (t["duration"]?.jsonPrimitive?.longOrNull) ?: 0L,
                coverUrl = cover,
                audioUrl = PlaylistLinks.YT_SEARCH_PREFIX + "$title $artist".trim(),
                genre = "",
                releaseDate = ""
            )
        }.distinctBy { it.id }
        if (songs.isEmpty()) throw IllegalStateException("No songs found in this Spotify $type")

        // The embed only has the playlist's cover; fetch each song's own art (an album's songs share it).
        val withArt = if (type == "album") songs else songs.withSpotifyTrackArt()

        return ImportedPlaylist(
            name = name,
            description = entity.string("subtitle")?.let { "Imported from Spotify · $it" } ?: "Imported from Spotify",
            coverUrl = cover,
            songs = withArt,
            source = PlaylistSource.SPOTIFY,
            sourceUrl = "",
            skippedNonMusic = skipped
        )
    }

    /** Per-track cover art from Spotify's oEmbed endpoint (~1 KB each), 8 at a time. */
    private suspend fun List<Song>.withSpotifyTrackArt(): List<Song> = coroutineScope {
        val gate = Semaphore(8)
        map { song ->
            async {
                val art = gate.withPermit {
                    runCatching {
                        val body = get("https://open.spotify.com/oembed?url=spotify:track:${song.id.removePrefix("sp_")}")
                        json.parseToJsonElement(body).jsonObject.string("thumbnail_url")
                    }.getOrNull()
                }
                if (art != null) song.copy(coverUrl = art) else song
            }
        }.awaitAll()
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Couldn't open link (HTTP ${response.code})")
            return response.body?.string().orEmpty()
        }
    }

    /** spotify.link/xyz -> open.spotify.com/playlist/… (OkHttp follows the redirect). */
    private fun resolveRedirect(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        okHttpClient.newCall(request).execute().use { response ->
            val finalUrl = response.request.url.toString()
            // Some short links land on a page that embeds the real link instead of redirecting.
            return if (PlaylistLinks.spotifyTarget(finalUrl) != null) finalUrl
            else PlaylistLinks.findSupportedLink(response.body?.string().orEmpty()) ?: finalUrl
        }
    }

    private fun JsonElement.path(vararg keys: String): JsonElement? =
        keys.fold(this as JsonElement?) { acc, key -> (acc as? JsonObject)?.get(key) }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
}
