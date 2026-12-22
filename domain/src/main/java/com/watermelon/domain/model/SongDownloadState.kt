package com.watermelon.domain.model

/** Where a song is in the download queue. "Already downloaded" is [Completed] tapped again. */
sealed interface SongDownloadState {
    data object NotDownloaded : SongDownloadState
    data object Queued : SongDownloadState
    /** [progress] is 0..1, or null while the size is still unknown. */
    data class Downloading(val progress: Float?) : SongDownloadState
    data object Completed : SongDownloadState
    data class Failed(val message: String) : SongDownloadState
}

/** Progress of a "download playlist" batch, in the playlist's own order. */
data class PlaylistDownloadProgress(
    val playlistName: String,
    val total: Int,
    val alreadyDownloaded: Int,
    val completed: Int,
    val failed: Int,
    /** Title of the song downloading now, null when the batch has finished. */
    val currentTitle: String?,
    val currentProgress: Float?,
    val cancelled: Boolean = false
) {
    val remaining: Int get() = (total - alreadyDownloaded - completed - failed).coerceAtLeast(0)
    val isFinished: Boolean get() = cancelled || remaining == 0
}

/** What [com.watermelon.domain.repository.DownloadRepository.enqueue] did with the songs it was given. */
data class EnqueueResult(val queued: Int, val alreadyDownloaded: Int)
