package com.watermelon.data.di

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

/** The audio cache and a data source that reads/writes it; both null if the cache couldn't open. */
@UnstableApi
class AudioCacheHolder(
    val cache: Cache?,
    val cacheDataSourceFactory: CacheDataSource.Factory?,
    /** Network source with the YouTube request fixes, for reads that should bypass the cache. */
    val httpDataSourceFactory: androidx.media3.datasource.DataSource.Factory
)

@UnstableApi
@Module
@InstallIn(SingletonComponent::class)
object MediaModule {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"

    @Provides
    @Singleton
    fun provideAudioCacheHolder(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient
    ): AudioCacheHolder {
        val cache = AudioCache.create(context)
        val http = OkHttpDataSource.Factory(playClient(okHttpClient)).setUserAgent(USER_AGENT)
        val factory = cache?.let {
            CacheDataSource.Factory()
                .setCache(it)
                .setUpstreamDataSourceFactory(http)
                // If the cache misbehaves, read from the network instead of failing playback.
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }
        return AudioCacheHolder(cache, factory, http)
    }

    private fun playClient(okHttpClient: OkHttpClient): OkHttpClient =
        okHttpClient.newBuilder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor(YouTubeStreamHeadersInterceptor())
            .build()

    @Provides
    @Singleton
    fun provideExoPlayer(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        audioCache: AudioCacheHolder
    ): ExoPlayer {
        val httpDataSourceFactory = OkHttpDataSource.Factory(playClient(okHttpClient))
            .setUserAgent(USER_AGENT)

        val plainDataSourceFactory: androidx.media3.datasource.DataSource.Factory =
            androidx.media3.datasource.DefaultDataSource.Factory(
                context,
                httpDataSourceFactory
            )

        val dataSourceFactory: androidx.media3.datasource.DataSource.Factory =
            audioCache.cacheDataSourceFactory
                ?.let { CacheRoutingDataSource.Factory(it, plainDataSourceFactory) }
                ?: plainDataSourceFactory

        val loadErrorPolicy = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(3) {
            override fun getRetryDelayMsFor(
                loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
            ): Long {
                return if (loadErrorInfo.errorCount < 3) 2000L else C.TIME_UNSET
            }
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,   // minBufferMs
                50_000,   // maxBufferMs
                500,      // bufferForPlaybackMs (start playing after 0.5s buffer)
                2_000     // bufferForPlaybackAfterRebufferMs
            )
            .build()

        // Quiet uploads (common in imported playlists) are raised to the level of the other songs.
        val leveling = com.watermelon.data.playback.LevelingAudioProcessor(context)
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(leveling))
                    .build()
        }

        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSourceFactory).setLoadErrorHandlingPolicy(loadErrorPolicy)
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setLoadControl(loadControl)
            // Exact: many songs only have a sync point every 10 seconds, so the nearest one is far off.
            .setSeekParameters(SeekParameters.EXACT)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                addListener(object : androidx.media3.common.Player.Listener {
                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) =
                        leveling.onSong(mediaItem?.mediaId)
                })
            }
    }
}
