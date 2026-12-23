package com.watermelon.data.repository

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.ExoPlayer
import com.watermelon.data.di.AudioCacheHolder
import com.watermelon.domain.repository.StreamingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

import java.util.concurrent.CopyOnWriteArrayList

@UnstableApi
@Singleton
class StreamingRepositoryImpl @Inject constructor(
    private val player: ExoPlayer,
    private val audioCache: AudioCacheHolder
) : StreamingRepository {

    private companion object {
        /** ~30s of audio at 128 kbps — enough for the next song to start without waiting. */
        const val PRELOAD_BYTES = 512L * 1024
        const val EXTRA_SONG_ID = "watermelon.songId"
        const val EXTRA_SOURCE_URL = "watermelon.sourceUrl"
    }

    private val listeners = CopyOnWriteArrayList<StreamingRepository.Callback>()
    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val isBuffering = playbackState == Player.STATE_BUFFERING
            listeners.forEach { it.onPlaybackStateChanged(isBuffering) }
            if (playbackState == Player.STATE_READY) {
                val dur = player.duration
                if (dur > 0) {
                    listeners.forEach { it.onDurationChanged(dur) }
                }
            }
            if (playbackState == Player.STATE_ENDED) {
                listeners.forEach { it.onPlaybackCompleted() }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            listeners.forEach { it.onIsPlayingChanged(isPlaying) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            listeners.forEach { it.onPositionDiscontinuity() }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val dur = player.duration
            if (dur > 0) {
                listeners.forEach { it.onDurationChanged(dur) }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
            ) {
                val dur = player.duration
                if (dur > 0) {
                    listeners.forEach { it.onDurationChanged(dur) }
                }
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val detail = "${error.errorCodeName}: ${error.localizedMessage ?: "Playback error"}"
            val httpStatus = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            val isNetwork = error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            Timber.w(error, "Playback error at ${player.currentPosition}ms (http=$httpStatus, network=$isNetwork)")
            listeners.forEach { it.onPlaybackError(detail, httpStatus, isNetwork) }
        }
    }

    init {
        player.addListener(listener)
    }

    override fun play(
        url: String,
        title: String,
        artist: String,
        artworkUrl: String,
        cacheKey: String?,
        sourceUrl: String?,
        startPositionMs: Long,
        playWhenReady: Boolean
    ) {
        val metadata = MediaMetadata.Builder()
            .setTitle(title.takeIf { it.isNotBlank() })
            .setArtist(artist.takeIf { it.isNotBlank() })
            .setArtworkUri(artworkUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
            .setExtras(android.os.Bundle().apply {
                putString(EXTRA_SONG_ID, cacheKey)
                putString(EXTRA_SOURCE_URL, sourceUrl)
            })
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(metadata)
            .apply {
                if (!cacheKey.isNullOrBlank() && audioCache.cache != null) {
                    setCustomCacheKey(com.watermelon.data.di.AudioCache.keyFor(cacheKey, url))
                }
            }
            .build()

        runCatching {
            player.stop()
            player.clearMediaItems()
        }
        player.setMediaItem(mediaItem, startPositionMs.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = playWhenReady
    }

    override fun recover(): Boolean {
        if (player.currentMediaItem == null) return false
        // After an error ExoPlayer is IDLE but keeps the item and position; prepare() reloads
        // from that position instead of starting the song over.
        player.prepare()
        player.play()
        return true
    }

    override suspend fun preload(url: String, cacheKey: String) {
        val factory = audioCache.cacheDataSourceFactory ?: return
        if (cacheKey.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) return
        withContext(Dispatchers.IO) {
            val dataSpec = DataSpec.Builder()
                .setUri(url)
                .setKey(com.watermelon.data.di.AudioCache.keyFor(cacheKey, url))
                .setLength(PRELOAD_BYTES)
                .build()
            val writer = CacheWriter(factory.createDataSource(), dataSpec, null, null)
            currentCoroutineContext()[Job]?.invokeOnCompletion { writer.cancel() }
            try {
                runInterruptible { writer.cache() }
                Timber.d("Preloaded $cacheKey")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Preloading is only a speed-up; never let it surface as an error.
                Timber.w(e, "Preload failed for $cacheKey")
            }
        }
    }

    override fun nowPlaying(): StreamingRepository.NowPlaying? {
        val item = player.currentMediaItem ?: return null
        val meta = item.mediaMetadata
        return StreamingRepository.NowPlaying(
            songId = meta.extras?.getString(EXTRA_SONG_ID)?.takeIf { it.isNotBlank() },
            sourceUrl = meta.extras?.getString(EXTRA_SOURCE_URL),
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            artworkUrl = meta.artworkUri?.toString().orEmpty()
        )
    }

    override fun pause() = player.pause()
    override fun resume() {
        // A tap on play after a failed load should retry, not sit silently in the error state.
        if (player.playbackState == Player.STATE_IDLE && player.currentMediaItem != null) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.play()
    }
    override fun stop() = player.stop()

    override fun seekTo(positionMs: Long) {
        // ExoPlayer accepts seekTo before STATE_READY only if there is a media item;
        // guard against IDLE timeline (where duration == TIME_UNSET) by clamping.
        val target = if (player.duration > 0) positionMs.coerceIn(0L, player.duration) else positionMs.coerceAtLeast(0L)
        player.seekTo(target)
    }

    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override fun isPlaying(): Boolean = player.isPlaying
    override fun isPlayRequested(): Boolean =
        player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
    override fun playWhenReady(): Boolean = player.playWhenReady
    override fun currentPosition(): Long = player.currentPosition.coerceAtLeast(0L)
    override fun duration(): Long = if (player.duration > 0) player.duration else 0L

    override fun addListener(callback: StreamingRepository.Callback) {
        listeners.add(callback)
    }

    override fun removeListener(callback: StreamingRepository.Callback) {
        listeners.remove(callback)
    }
}
