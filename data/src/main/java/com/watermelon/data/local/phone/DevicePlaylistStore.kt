package com.watermelon.data.local.phone

import android.content.Context
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.PlaylistSong
import com.watermelon.domain.model.PlaylistSource
import com.watermelon.domain.model.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Playlists imported from the phone. They point at files only this phone can read, so they're
 * kept here (app storage), never uploaded, and don't count toward the created-playlist limit.
 */
@Singleton
class DevicePlaylistStore @Inject constructor(@ApplicationContext private val context: Context) {

    companion object {
        const val ID_PREFIX = "phone-"
        fun isDeviceId(id: String) = id.startsWith(ID_PREFIX)
    }

    private val file = File(context.filesDir, "phone_playlists.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Playlist.serializer())
    private val mutex = Mutex()
    private val _playlists = MutableStateFlow(load())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    fun get(id: String): Playlist? = _playlists.value.firstOrNull { it.id == id }

    suspend fun create(name: String, description: String?, songs: List<Song>): Playlist = update { list ->
        val playlist = Playlist(
            id = ID_PREFIX + UUID.randomUUID(),
            name = name,
            description = description,
            coverUrl = songs.firstNotNullOfOrNull { it.coverUrl },
            ownerId = "phone",
            songs = songs.distinctBy { it.id }.mapIndexed { i, s -> s.toPlaylistSong(i) },
            source = PlaylistSource.PHONE
        )
        listOf(playlist) + list
    }.first()

    suspend fun addSongs(id: String, songs: List<Song>): Int {
        var added = 0
        update { list ->
            list.map { p ->
                if (p.id != id) return@map p
                val existing = p.songs.map { it.songId }.toSet()
                val fresh = songs.distinctBy { it.id }.filter { it.id !in existing }
                added = fresh.size
                p.copy(
                    songs = p.songs + fresh.mapIndexed { i, s -> s.toPlaylistSong(p.songs.size + i) },
                    coverUrl = p.coverUrl ?: fresh.firstNotNullOfOrNull { it.coverUrl },
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
        return added
    }

    suspend fun replaceSongs(id: String, songs: List<Song>) = update { list ->
        list.map { p ->
            if (p.id == id) p.copy(songs = songs.distinctBy { it.id }.mapIndexed { i, s -> s.toPlaylistSong(i) }, updatedAt = System.currentTimeMillis())
            else p
        }
    }

    suspend fun removeSong(id: String, songId: String) = update { list ->
        list.map { p ->
            if (p.id == id) p.copy(
                songs = p.songs.filter { it.songId != songId }.mapIndexed { i, s -> s.copy(position = i) },
                updatedAt = System.currentTimeMillis()
            ) else p
        }
    }

    suspend fun rename(id: String, name: String, description: String?) = update { list ->
        list.map { p -> if (p.id == id) p.copy(name = name, description = description, updatedAt = System.currentTimeMillis()) else p }
    }

    suspend fun delete(id: String) = update { list -> list.filter { it.id != id } }

    /** Removes all phone playlists and their saved covers (the account on this phone changed). */
    suspend fun clear() {
        update { emptyList() }
        runCatching { File(context.filesDir, "phone_art").deleteRecursively() }
    }

    private suspend fun update(change: (List<Playlist>) -> List<Playlist>): List<Playlist> = mutex.withLock {
        val updated = change(_playlists.value)
        _playlists.value = updated
        runCatching { file.writeText(json.encodeToString(serializer, updated)) }
            .onFailure { Timber.e(it, "Could not save phone playlists") }
        updated
    }

    private fun load(): List<Playlist> = runCatching {
        if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyList()
    }.onFailure { Timber.e(it, "Could not read phone playlists") }.getOrDefault(emptyList())

    private fun Song.toPlaylistSong(position: Int) = PlaylistSong(
        songId = id,
        position = position,
        title = title,
        artist = artistName,
        coverUrl = coverUrl,
        audioUrl = audioUrl
    )
}
