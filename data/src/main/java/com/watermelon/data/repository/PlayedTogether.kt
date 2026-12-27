package com.watermelon.data.repository

import com.watermelon.data.cloud.CloudClient
import com.watermelon.domain.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Songs that several other listeners play as well as this one, worked out by the cloud every
 * night. Empty while too few people share a song; suggestions work without it.
 */
@Singleton
class PlayedTogether @Inject constructor(private val cloud: CloudClient) {
    @Serializable
    private data class Row(val id: String, val title: String = "", val artist: String? = null, val cover_url: String? = null)

    /** Answers for this session: the lists change once a day. */
    private val known = object : LinkedHashMap<String, List<Song>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<Song>>) = size > 200
    }

    suspend fun with(song: Song): List<Song> {
        if (!VIDEO_ID.matches(song.id)) return emptyList() // files on this phone and other sources stay private
        synchronized(known) { known[song.id] }?.let { return it }
        return try {
            withTimeoutOrNull(5_000) {
                cloud.json.decodeFromJsonElement<List<Row>>(cloud.get("/v1/songs/${song.id}/together")).map { it.toSong() }
                    .also { synchronized(known) { known[song.id] = it } }
            }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.d("Played together unavailable: ${e.message}")
            emptyList()
        }
    }

    private fun Row.toSong() = Song(
        id = id, title = title, artistId = "", artistName = artist.orEmpty(), albumId = null, albumName = null, durationMs = 0L,
        coverUrl = cover_url?.ifBlank { null } ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg", audioUrl = null, genre = null, releaseDate = null
    )

    private companion object { val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}") }
}
