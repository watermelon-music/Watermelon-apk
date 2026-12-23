package com.watermelon.data.repository

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.watermelon.data.di.AudioCache
import com.watermelon.data.di.AudioCacheHolder
import com.watermelon.data.local.dao.DownloadDao
import com.watermelon.data.local.entity.DownloadedSongEntity
import com.watermelon.domain.model.DownloadedSong
import com.watermelon.domain.model.EnqueueResult
import com.watermelon.domain.model.PlaylistDownloadProgress
import com.watermelon.domain.model.Song
import com.watermelon.domain.model.SongDownloadState
import com.watermelon.domain.repository.DownloadRepository
import com.watermelon.domain.repository.UrlExtractorRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Downloads songs one at a time from an in-app queue.
 *
 * Audio is read through the player's cache, so a song that was just played is copied from
 * disk and only the missing part is fetched (with the same YouTube request fixes the player
 * uses — without them YouTube throttles downloads to playback speed). A dropped connection
 * resumes from the last byte written instead of starting over.
 */
@UnstableApi
@Singleton
class DownloadRepositoryImpl @Inject constructor(
    private val downloadDao: DownloadDao,
    private val urlExtractor: UrlExtractorRepository,
    private val audioCache: AudioCacheHolder,
    @ApplicationContext private val context: Context,
    private val activityLog: com.watermelon.data.listening.ActivityLog,
    private val librarySync: dagger.Lazy<com.watermelon.data.cloud.LibrarySync>
) : DownloadRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val queue = ArrayDeque<Song>()
    private var worker: Job? = null
    private var currentJob: Job? = null
    /** Songs whose last attempt failed, kept so "Retry failed" can queue them again. */
    private val failedSongs = LinkedHashMap<String, Song>()

    private val _downloadStates = MutableStateFlow<Map<String, SongDownloadState>>(emptyMap())
    override val downloadStates: StateFlow<Map<String, SongDownloadState>> = _downloadStates.asStateFlow()

    private val _playlistProgress = MutableStateFlow<PlaylistDownloadProgress?>(null)
    override val playlistProgress: StateFlow<PlaylistDownloadProgress?> = _playlistProgress.asStateFlow()
    /** Song ids belonging to the running playlist batch. */
    private var batchIds: Set<String> = emptySet()
    /** Set when the worker processed a batch song, so the summary is shown once per batch. */
    @Volatile private var batchTouched = false

    override fun getDownloads(): Flow<List<DownloadedSong>> =
        downloadDao.getAll().map { list -> list.map { it.toDomain() } }

    override suspend fun stateOf(songId: String): SongDownloadState {
        _downloadStates.value[songId]?.let { if (it !is SongDownloadState.Completed) return it }
        return if (isDownloaded(songId)) SongDownloadState.Completed else SongDownloadState.NotDownloaded
    }

    override suspend fun enqueue(songs: List<Song>, playlistName: String?): EnqueueResult {
        var queued = 0
        var already = 0
        val unique = songs.distinctBy { it.id }
        unique.forEach { activityLog.record(com.watermelon.data.listening.ActivityLog.Kind.DOWNLOAD, it.artistName) }
        queueMutex.withLock {
            for (song in unique) {
                val state = _downloadStates.value[song.id]
                when {
                    isDownloaded(song.id) -> already++
                    state is SongDownloadState.Queued || state is SongDownloadState.Downloading -> Unit
                    else -> {
                        queue.addLast(song)
                        failedSongs.remove(song.id)
                        setState(song.id, SongDownloadState.Queued)
                        queued++
                    }
                }
            }
            if (playlistName != null) {
                batchIds = unique.map { it.id }.toSet()
                _playlistProgress.value = PlaylistDownloadProgress(
                    playlistName = playlistName,
                    total = unique.size,
                    alreadyDownloaded = already,
                    completed = 0,
                    failed = 0,
                    currentTitle = null,
                    currentProgress = null
                )
            }
            startWorkerLocked()
        }
        if (playlistName != null && queued == 0) notifyBatchFinished()
        return EnqueueResult(queued = queued, alreadyDownloaded = already)
    }

    override fun cancelAll() {
        scope.launch {
            queueMutex.withLock {
                queue.forEach { clearState(it.id) }
                queue.clear()
                currentJob?.cancel()
                _playlistProgress.update { it?.copy(cancelled = true, currentTitle = null, currentProgress = null) }
            }
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    override suspend fun retryFailed(): EnqueueResult {
        val songs = queueMutex.withLock { failedSongs.values.toList() }
        val name = _playlistProgress.value?.playlistName
        if (name != null && songs.any { it.id in batchIds }) {
            // Continue the same batch: failed songs move back to "remaining".
            _playlistProgress.update { it?.copy(failed = 0, cancelled = false) }
            var queued = 0
            queueMutex.withLock {
                songs.forEach { song ->
                    queue.addLast(song)
                    failedSongs.remove(song.id)
                    setState(song.id, SongDownloadState.Queued)
                    queued++
                }
                startWorkerLocked()
            }
            return EnqueueResult(queued, 0)
        }
        return enqueue(songs)
    }

    private fun startWorkerLocked() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val song = queueMutex.withLock { queue.removeFirstOrNull() } ?: break
                val job = scope.launch { downloadOne(song) }
                queueMutex.withLock { currentJob = job }
                job.join()
            }
            queueMutex.withLock { currentJob = null }
            if (batchTouched) {
                batchTouched = false
                if (_playlistProgress.value?.cancelled == false) notifyBatchFinished()
            }
        }
    }

    private suspend fun downloadOne(song: Song) {
        val inBatch = song.id in batchIds
        if (inBatch) batchTouched = true
        setState(song.id, SongDownloadState.Downloading(null))
        if (inBatch) _playlistProgress.update { it?.copy(currentTitle = song.title, currentProgress = null) }
        var lastNotified = -1
        try {
            val sourceUrl = song.audioUrl?.takeIf { it.isNotBlank() } ?: "https://www.youtube.com/watch?v=${song.id}"
            var directUrl = urlExtractor.extractAudioUrl(sourceUrl).getOrThrow()
            val dir = File(context.filesDir, "downloads").apply { mkdirs() }
            val part = File(dir, "${song.id}.part")
            val onProgress: (Float?) -> Unit = { progress ->
                setState(song.id, SongDownloadState.Downloading(progress))
                if (inBatch) _playlistProgress.update { it?.copy(currentProgress = progress) }
                val pct = ((progress ?: 0f) * 100).toInt()
                if (pct >= lastNotified + 5) {
                    lastNotified = pct
                    notifyProgress(song.title, progress)
                }
            }
            try {
                fetchToFile(directUrl, song.id, part, onProgress)
            } catch (e: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                // Stream links expire; a 403/410 means "get a fresh link", so try once more.
                if (e.responseCode != 403 && e.responseCode != 410) throw e
                urlExtractor.invalidateCache(sourceUrl)
                directUrl = urlExtractor.extractAudioUrl(sourceUrl).getOrThrow()
                fetchToFile(directUrl, song.id, part, onProgress)
            }
            val dest = File(dir, "${song.id}.${extensionFor(directUrl)}")
            dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            record(song, dest)
            setState(song.id, SongDownloadState.Completed)
            if (inBatch) _playlistProgress.update { it?.copy(completed = it.completed + 1, currentTitle = null, currentProgress = null) }
            Timber.i("Downloaded ${song.id} (${dest.length()} bytes)")
        } catch (e: CancellationException) {
            File(context.filesDir, "downloads/${song.id}.part").delete()
            clearState(song.id)
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Download failed for ${song.id}")
            File(context.filesDir, "downloads/${song.id}.part").delete()
            queueMutex.withLock { failedSongs[song.id] = song }
            setState(song.id, SongDownloadState.Failed(e.message ?: "Download failed"))
            if (inBatch) _playlistProgress.update { it?.copy(failed = it.failed + 1, currentTitle = null, currentProgress = null) }
        }
        // Single-song downloads clear their notification when done; batches show a summary.
        if (!inBatch) {
            val state = _downloadStates.value[song.id]
            if (state is SongDownloadState.Completed) notifyDone("Downloaded", song.title) else NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    /** Copies the stream to [file], resuming after network errors (up to [MAX_ATTEMPTS] times). */
    private suspend fun fetchToFile(url: String, songId: String, file: File, onProgress: (Float?) -> Unit) =
        withContext(Dispatchers.IO) {
            var written = 0L
            var total = C.LENGTH_UNSET.toLong()
            var attempt = 0
            val buffer = ByteArray(64 * 1024)
            FileOutputStream(file).use { out ->
                while (true) {
                    val source = (audioCache.cacheDataSourceFactory ?: audioCache.httpDataSourceFactory).createDataSource()
                    try {
                        val spec = DataSpec.Builder()
                            .setUri(url)
                            .setPosition(written)
                            .setKey(AudioCache.keyFor(songId, url))
                            .build()
                        val length = source.open(spec)
                        if (total == C.LENGTH_UNSET.toLong() && length != C.LENGTH_UNSET.toLong()) total = written + length
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = source.read(buffer, 0, buffer.size)
                            if (read == C.RESULT_END_OF_INPUT) break
                            out.write(buffer, 0, read)
                            written += read
                            onProgress(if (total > 0) (written.toFloat() / total).coerceIn(0f, 1f) else null)
                        }
                        if (total > 0 && written < total) throw IOException("Connection closed at $written of $total bytes")
                        return@withContext
                    } catch (e: IOException) {
                        if (e is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException || ++attempt >= MAX_ATTEMPTS) throw e
                        Timber.w(e, "Download interrupted at $written bytes, retrying ($attempt)")
                        delay(1000L * attempt)
                    } finally {
                        runCatching { source.close() }
                    }
                }
            }
        }

    private suspend fun record(song: Song, file: File) {
        librarySync.get().soon()
        downloadDao.insert(
            DownloadedSongEntity(
                songId = song.id,
                title = song.title,
                artist = song.artistName,
                coverUrl = song.coverUrl,
                localFilePath = file.absolutePath,
                fileSize = file.length(),
                downloadedAt = System.currentTimeMillis()
            )
        )
    }

    private fun setState(songId: String, state: SongDownloadState) =
        _downloadStates.update { it + (songId to state) }

    private fun clearState(songId: String) = _downloadStates.update { it - songId }

    override suspend fun deleteDownload(songId: String): Result<Unit> = runCatching {
        librarySync.get().soon()
        val entity = downloadDao.getById(songId)
        if (entity != null) {
            val path = entity.localFilePath
            if (path.startsWith("content://")) {
                try { context.contentResolver.delete(Uri.parse(path), null, null) } catch (_: Exception) {}
            } else {
                File(path).delete()
            }
            downloadDao.deleteById(songId)
        }
        clearState(songId)
    }.onFailure { Timber.e(it, "deleteDownload failed for $songId") }

    override suspend fun cleanupMissingFiles(): Result<Unit> = runCatching {
        downloadDao.getAll().first()
            .filterNot { fileExists(it.localFilePath) }
            .forEach { downloadDao.deleteById(it.songId) }
    }.onFailure { Timber.e(it, "cleanupMissingFiles failed") }

    override suspend fun isDownloaded(songId: String): Boolean {
        val entity = downloadDao.getById(songId) ?: return false
        return withContext(Dispatchers.IO) { fileExists(entity.localFilePath) }
    }

    override suspend fun getDownloadPath(songId: String): String? {
        val path = downloadDao.getById(songId)?.localFilePath ?: return null
        return path.takeIf { withContext(Dispatchers.IO) { fileExists(it) } }
    }

    private fun fileExists(path: String): Boolean =
        if (path.startsWith("content://")) {
            try {
                context.contentResolver.query(Uri.parse(path), arrayOf(MediaStore.Audio.Media._ID), null, null, null)
                    ?.use { it.moveToFirst() } ?: false
            } catch (_: Exception) {
                false
            }
        } else {
            File(path).let { it.exists() && it.length() > 0 }
        }

    // ── Notifications ────────────────────────────────────────────────────────

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
                        .apply { description = "Song and playlist download progress" }
                )
            }
        }
    }

    private fun openAppIntent() = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        android.app.PendingIntent.getActivity(context, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun notifyProgress(title: String, progress: Float?) {
        if (!canNotify()) return
        ensureChannel()
        val batch = _playlistProgress.value?.takeIf { !it.isFinished }
        val text = batch?.let { "${it.completed + it.alreadyDownloaded + 1} of ${it.total} · $title" } ?: title
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(batch?.let { "Downloading ${it.playlistName}" } ?: "Downloading")
            .setContentText(text)
            .setProgress(100, ((progress ?: 0f) * 100).toInt(), progress == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun notifyDone(title: String, text: String) {
        if (!canNotify()) return
        ensureChannel()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun notifyBatchFinished() {
        val p = _playlistProgress.value ?: return
        val parts = buildList {
            if (p.completed > 0) add("${p.completed} downloaded")
            if (p.alreadyDownloaded > 0) add("${p.alreadyDownloaded} already saved")
            if (p.failed > 0) add("${p.failed} failed")
        }
        notifyDone("${p.playlistName} downloaded", parts.joinToString(" · ").ifEmpty { "Nothing to download" })
    }

    private fun extensionFor(url: String): String {
        val mime = Uri.parse(url).getQueryParameter("mime").orEmpty()
        return when {
            "webm" in mime -> "webm"
            "mp4" in mime || "m4a" in mime -> "m4a"
            url.substringBefore('?').endsWith(".mp3", ignoreCase = true) -> "mp3"
            url.substringBefore('?').endsWith(".ogg", ignoreCase = true) -> "ogg"
            else -> "audio"
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
        const val CHANNEL_ID = "watermelon_downloads"
        const val NOTIFICATION_ID = 4242
    }
}

private fun DownloadedSongEntity.toDomain(): DownloadedSong = DownloadedSong(
    songId = songId,
    title = title,
    artist = artist,
    coverUrl = coverUrl,
    localFilePath = localFilePath,
    fileSize = fileSize,
    downloadedAt = downloadedAt
)
