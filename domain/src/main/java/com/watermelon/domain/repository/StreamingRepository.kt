package com.watermelon.domain.repository

interface StreamingRepository {
    /**
     * @param cacheKey stable id for the song (e.g. YouTube video id). When set, the audio is
     * kept in the on-disk cache under this key so replays and preloads hit the cache even
     * though stream URLs change. Leave null for live radio and local files.
     */
    fun play(
        url: String,
        title: String = "",
        artist: String = "",
        artworkUrl: String = "",
        cacheKey: String? = null,
        sourceUrl: String? = null,
        startPositionMs: Long = 0L,
        /** false = load it but stay paused (the user paused while it was loading). */
        playWhenReady: Boolean = true
    )

    /**
     * Re-prepares the current item after an error, continuing from where it stopped.
     * Returns false if there is nothing loaded to recover.
     */
    fun recover(): Boolean

    /**
     * What the shared player is currently loaded with, or null if nothing. Lets a freshly
     * created screen (e.g. app reopened from the media notification) show the playing song.
     */
    fun nowPlaying(): NowPlaying?

    data class NowPlaying(
        /** Song id passed as cacheKey to [play]; null for radio and local files. */
        val songId: String?,
        /** The original (pre-extraction) URL passed to [play], if any. */
        val sourceUrl: String?,
        val title: String,
        val artist: String,
        val artworkUrl: String
    )

    /** Downloads the first part of a song into the cache so it starts instantly when played. */
    suspend fun preload(url: String, cacheKey: String)
    fun pause()
    fun resume()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
    fun isPlaying(): Boolean
    /** Playing, or buffering and about to: "pause" is what the user would want next. */
    fun isPlayRequested(): Boolean
    /** The engine's own play/pause switch, whatever state the song is in (also after an error). */
    fun playWhenReady(): Boolean
    fun currentPosition(): Long
    fun duration(): Long
    fun addListener(callback: Callback)
    fun removeListener(callback: Callback)

    interface Callback {
        fun onPlaybackStateChanged(isBuffering: Boolean)
        fun onIsPlayingChanged(isPlaying: Boolean)
        fun onPositionDiscontinuity()
        fun onDurationChanged(durationMs: Long)
        /** [error] is "ERROR_CODE_NAME: message"; [httpStatus] is set for HTTP failures. */
        fun onPlaybackError(error: String, httpStatus: Int? = null, isNetworkError: Boolean = false)
        fun onPlaybackCompleted()
    }
}
