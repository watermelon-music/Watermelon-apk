package com.watermelon.domain.repository

import com.watermelon.domain.model.DownloadedSong
import com.watermelon.domain.model.EnqueueResult
import com.watermelon.domain.model.PlaylistDownloadProgress
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.SongDownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface DownloadRepository {
    fun getDownloads(): Flow<List<DownloadedSong>>

    /** Live state of every song that is queued, downloading or failed in this session. */
    val downloadStates: StateFlow<Map<String, SongDownloadState>>

    /** Playlist downloads of this session (running or finished), by playlist id. */
    val playlistProgress: StateFlow<Map<String, PlaylistDownloadProgress>>

    /** State of one song, checking the file on disk for finished downloads. */
    suspend fun stateOf(songId: String): SongDownloadState

    /**
     * Queues the songs that are not downloaded yet, in order, and skips the rest.
     * With [playlistId] the batch is tracked in [playlistProgress] and announced with a
     * notification when it finishes. The queue survives the app being closed.
     */
    suspend fun enqueue(songs: List<Song>, playlistId: String? = null, playlistName: String? = null): EnqueueResult

    /** Stops downloading a playlist, except songs that something else asked for too. */
    fun cancelPlaylist(playlistId: String)

    /** Queues again every song whose download failed. */
    suspend fun retryFailed(): EnqueueResult

    suspend fun deleteDownload(songId: String): Result<Unit>
    suspend fun cleanupMissingFiles(): Result<Unit>

    /** True only if the song is recorded as downloaded and its file still exists. */
    suspend fun isDownloaded(songId: String): Boolean
    suspend fun getDownloadPath(songId: String): String?
}
