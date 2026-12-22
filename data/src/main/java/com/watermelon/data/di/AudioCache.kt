package com.watermelon.data.di

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import timber.log.Timber
import java.io.File

/**
 * On-disk audio cache for streamed songs.
 *
 * Songs are written here while they play. Once the cache reaches [MAX_BYTES] the
 * least-recently-played songs are deleted automatically, so it never grows past the limit.
 */
@UnstableApi
object AudioCache {
    const val MAX_BYTES = 50L * 1024 * 1024
    private const val DIR_NAME = "audio_cache"

    /**
     * Cache key for a song: stable across the ever-changing stream URLs, but separate per
     * audio format (itag), so bytes from two qualities are never mixed in one cached file.
     */
    fun keyFor(songId: String, url: String? = null): String {
        val itag = url?.let { runCatching { Uri.parse(it).getQueryParameter("itag") }.getOrNull() }
        return if (itag.isNullOrBlank()) "song:$songId" else "song:$songId:$itag"
    }

    /** Returns the cache, or null if it can't be opened (the app then streams without caching). */
    fun create(context: Context): Cache? {
        val dir = File(context.cacheDir, DIR_NAME)
        return runCatching { open(context, dir) }
            .recoverCatching {
                // A corrupt index can make SimpleCache throw; wipe it and try once more.
                Timber.w(it, "Audio cache corrupt, resetting")
                SimpleCache.delete(dir, StandaloneDatabaseProvider(context))
                open(context, dir)
            }
            .onFailure { Timber.e(it, "Audio cache disabled") }
            .getOrNull()
    }

    private fun open(context: Context, dir: File): Cache =
        SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_BYTES), StandaloneDatabaseProvider(context))
}

/**
 * Sends requests that carry a cache key (songs played with a cacheKey) through [cached],
 * and everything else — live radio, HLS, local files — straight to [plain].
 */
@UnstableApi
class CacheRoutingDataSource(
    private val cached: DataSource,
    private val plain: DataSource
) : DataSource {

    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        cached.addTransferListener(transferListener)
        plain.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val scheme = dataSpec.uri.scheme
        val useCache = dataSpec.key != null && (scheme == "http" || scheme == "https")
        val source = if (useCache) cached else plain
        active = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(active).read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory(
        private val cached: DataSource.Factory,
        private val plain: DataSource.Factory
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            CacheRoutingDataSource(cached.createDataSource(), plain.createDataSource())
    }
}
