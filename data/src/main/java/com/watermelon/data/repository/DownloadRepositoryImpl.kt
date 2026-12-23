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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

    /** Guards everything down to [batches]: they only make sense together. */
    private val queueMutex = Mutex()
    private val queue = ArrayDeque<Song>()
    /** The song downloading now (already taken off [queue]). */
    private var running: Pair<Song, Job>? = null
    /** Non-null exactly while something works through [queue]; cleared under the lock. */
    private var worker: Job? = null
    /** Songs whose last attempt failed, kept so "Retry failed" can queue them again. */
    private val failedSongs = LinkedHashMap<String, Song>()
    /** Failed only because of the connection: tried again when the app next starts. */
    private val failedOffline = HashSet<String>()
    /** Songs asked for on their own, so cancelling a playlist doesn't drop them. */
    private val singles = HashSet<String>()

    /** A playlist being downloaded. A song can be in several, however it got into the queue. */
    @Serializable
    private data class Batch(
        val playlistId: String,
        val name: String,
        val total: Int,
        val already: Int,
        val waiting: Set<String>,
        val done: Int = 0,
        val failed: Set<String> = emptySet(),
        val cancelled: Boolean = false
    )

    /** What survives the app being closed. */
    @Serializable
    private data class SavedQueue(val songs: List<Song>, val singles: Set<String>, val batches: List<Batch>)

    private data class Current(val songId: String, val title: String, val progress: Float?)

    private val batches = MutableStateFlow<Map<String, Batch>>(emptyMap())
    private val current = MutableStateFlow<Current?>(null)

    private val _downloadStates = MutableStateFlow<Map<String, SongDownloadState>>(emptyMap())
    override val downloadStates: StateFlow<Map<String, SongDownloadState>> = _downloadStates.asStateFlow()

    override val playlistProgress: StateFlow<Map<String, PlaylistDownloadProgress>> =
        combine(batches, current) { all, now -> all.mapValues { (_, b) -> b.progress(now) } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun Batch.progress(now: Current?): PlaylistDownloadProgress {
        val mine = now?.takeIf { it.songId in waiting }
        return PlaylistDownloadProgress(name, total, already, done, failed.size, mine?.title, mine?.progress, cancelled)
    }

    private val queueFile = File(context.filesDir, "download_queue.json")
    private val json = Json { ignoreUnknownKeys = true }

    init {
        scope.launch { restoreQueue() }
    }

    /** Carries on with what was still waiting when the app was closed. */
    private suspend fun restoreQueue() = queueMutex.withLock {
        if (!queueFile.exists()) return@withLock
        val saved = runCatching { json.decodeFromString<SavedQueue>(queueFile.readText()) }
            .onFailure { Timber.w(it, "Saved download queue unreadable"); queueFile.delete() }
            .getOrNull() ?: return@withLock
        val known = queue.map { it.id }.toSet()
        val songs = saved.songs.filter { it.id !in known && !isDownloaded(it.id) }
        songs.forEach { queue.addLast(it); setState(it.id, SongDownloadState.Queued) }
        singles += saved.singles
        val waitingIds = queue.map { it.id }.toSet()
        val restored = saved.batches.map { b ->
            val waiting = b.waiting intersect waitingIds
            b.copy(waiting = waiting, done = b.done + (b.waiting.size - waiting.size))
        }.filter { it.waiting.isNotEmpty() }.associateBy { it.playlistId }
        batches.update { restored + it }
        if (songs.isNotEmpty()) Timber.i("Resuming ${songs.size} downloads")
        startWorkerLocked()
    }

    private fun saveQueueLocked() {
        val songs = listOfNotNull(running?.first) + queue + failedSongs.values.filter { it.id in failedOffline }
        runCatching {
            if (songs.isEmpty()) queueFile.delete()
            else queueFile.writeText(json.encodeToString(SavedQueue(songs, singles, batches.value.values.filter { it.waiting.isNotEmpty() || it.failed.isNotEmpty() }
                .map { b -> b.copy(waiting = b.waiting + (b.failed intersect failedOffline), failed = b.failed - failedOffline) })))
        }.onFailure { Timber.w(it, "Saving the download queue failed") }
    }

    override fun getDownloads(): Flow<List<DownloadedSong>> =
        downloadDao.getAll().map { list -> list.map { it.toDomain() } }

    override suspend fun stateOf(songId: String): SongDownloadState {
        _downloadStates.value[songId]?.let { if (it !is SongDownloadState.Completed) return it }
        return if (isDownloaded(songId)) SongDownloadState.Completed else SongDownloadState.NotDownloaded
    }

    override suspend fun enqueue(songs: List<Song>, playlistId: String?, playlistName: String?): EnqueueResult = withContext(Dispatchers.IO) {
        val unique = songs.distinctBy { it.id }
        unique.forEach { activityLog.record(com.watermelon.data.listening.ActivityLog.Kind.DOWNLOAD, it.artistName) }
        queueMutex.withLock {
            val missing = unique.filterNot { isDownloaded(it.id) }
            val already = unique.size - missing.size
            val inQueue = queue.map { it.id }.toSet() + listOfNotNull(running?.first?.id)
            missing.filter { it.id !in inQueue }.forEach { addLocked(it) }
            if (playlistId == null) {
                singles += missing.map { it.id }
            } else {
                val batch = Batch(playlistId, playlistName.orEmpty(), unique.size, already, missing.map { it.id }.toSet())
                batches.update { it + (playlistId to batch) }
                if (missing.isEmpty()) notifyBatchFinished(batch)
            }
            saveQueueLocked()
            startWorkerLocked()
            EnqueueResult(queued = missing.size, alreadyDownloaded = already)
        }
    }

    private fun addLocked(song: Song) {
        queue.addLast(song)
        failedSongs.remove(song.id)
        failedOffline.remove(song.id)
        setState(song.id, SongDownloadState.Queued)
    }

    override fun cancelPlaylist(playlistId: String) {
        scope.launch {
            queueMutex.withLock {
                val batch = batches.value[playlistId] ?: return@withLock
                val stillWanted = singles + batches.value.values.filter { it.playlistId != playlistId && !it.cancelled }.flatMap { it.waiting }
                dropLocked(batch.waiting - stillWanted)
                batches.update { it + (playlistId to batch.copy(cancelled = true, waiting = emptySet())) }
                saveQueueLocked()
            }
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    /** Takes [ids] out of the queue and stops the one in progress. */
    private fun dropLocked(ids: Set<String>): Job? {
        queue.removeAll { it.id in ids }
        val job = running?.takeIf { it.first.id in ids }?.second
        job?.cancel()
        ids.forEach { singles.remove(it); clearState(it) }
        return job
    }

    override suspend fun retryFailed(): EnqueueResult = queueMutex.withLock {
        val songs = failedSongs.values.toList()
        val ids = songs.map { it.id }.toSet()
        songs.forEach { addLocked(it) }
        // Failed songs move back to "waiting" in every playlist they belong to.
        batches.update { all ->
            all.mapValues { (_, b) ->
                val again = b.failed intersect ids
                if (again.isEmpty()) b else b.copy(waiting = b.waiting + again, failed = b.failed - again, cancelled = false)
            }
        }
        saveQueueLocked()
        startWorkerLocked()
        EnqueueResult(songs.size, 0)
    }

    private fun startWorkerLocked() {
        if (worker != null || queue.isEmpty()) return
        worker = scope.launch {
            while (true) {
                val job = queueMutex.withLock {
                    val song = queue.removeFirstOrNull()
                    if (song == null) {
                        // Under the lock: a song added from now on starts a new worker.
                        worker = null
                        null
                    } else {
                        // Started below, so cancelling can always find it here first.
                        scope.launch(start = CoroutineStart.LAZY) { downloadOne(song) }.also { running = song to it }
                    }
                } ?: break
                job.join()
                queueMutex.withLock {
                    running = null
                    current.value = null
                    saveQueueLocked()
                }
            }
        }
    }

    /** [songId] is finished: counts it in every playlist waiting for it and announces completed ones. */
    private suspend fun settle(song: Song, ok: Boolean) {
        val finished = queueMutex.withLock {
            singles.remove(song.id)
            val before = batches.value
            batches.update { all ->
                all.mapValues { (_, b) ->
                    when {
                        song.id !in b.waiting && song.id !in b.failed -> b
                        ok -> b.copy(waiting = b.waiting - song.id, failed = b.failed - song.id, done = b.done + 1)
                        else -> b.copy(waiting = b.waiting - song.id, failed = b.failed + song.id)
                    }
                }
            }
            val touched = batches.value.values.filter { it != before[it.playlistId] && !it.cancelled }
            if (touched.isEmpty()) null else touched.filter { it.waiting.isEmpty() }
        }
        when {
            // Not part of a playlist: its own notification.
            finished == null && ok -> notifyDone("Downloaded", song.title)
            finished == null -> NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            else -> finished.forEach { notifyBatchFinished(it) }
        }
    }

    private suspend fun downloadOne(song: Song) {
        setState(song.id, SongDownloadState.Downloading(null))
        current.value = Current(song.id, song.title, null)
        var lastNotified = -1
        try {
            val sourceUrl = song.audioUrl?.takeIf { it.isNotBlank() } ?: "https://www.youtube.com/watch?v=${song.id}"
            var directUrl = urlExtractor.extractAudioUrl(sourceUrl).getOrThrow()
            val dir = File(context.filesDir, "downloads").apply { mkdirs() }
            val part = File(dir, "${song.id}.part")
            val onProgress: (Float?) -> Unit = { progress ->
                setState(song.id, SongDownloadState.Downloading(progress))
                current.value = Current(song.id, song.title, progress)
                val pct = ((progress ?: 0f) * 100).toInt()
                if (pct >= lastNotified + 5) {
                    lastNotified = pct
                    notifyProgress(song, progress)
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
            currentCoroutineContext().ensureActive()
            val dest = File(dir, "${song.id}.${extensionFor(directUrl)}")
            dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            record(song, dest)
            setState(song.id, SongDownloadState.Completed)
            settle(song, ok = true)
            Timber.i("Downloaded ${song.id} (${dest.length()} bytes)")
        } catch (e: CancellationException) {
            File(context.filesDir, "downloads/${song.id}.part").delete()
            clearState(song.id)
            throw e
        } catch (e: Exception) {
            // A cancelled link lookup can surface as an ordinary error.
            if (!currentCoroutineContext().isActive) {
                clearState(song.id)
                return
            }
            Timber.w(e, "Download failed for ${song.id}")
            File(context.filesDir, "downloads/${song.id}.part").delete()
            queueMutex.withLock {
                failedSongs[song.id] = song
                if (e is IOException && e !is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) failedOffline += song.id
            }
            setState(song.id, SongDownloadState.Failed(e.message ?: "Download failed"))
            settle(song, ok = false)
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
        // Still waiting or downloading: stop that first, or the file would come back.
        val job = queueMutex.withLock {
            dropLocked(setOf(songId)).also {
                failedSongs.remove(songId)
                failedOffline.remove(songId)
                batches.update { all ->
                    all.mapValues { (_, b) -> if (songId in b.waiting) b.copy(waiting = b.waiting - songId, total = b.total - 1) else b }
                }
                saveQueueLocked()
            }
        }
        job?.join()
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
    private fun notifyProgress(song: Song, progress: Float?) {
        if (!canNotify()) return
        ensureChannel()
        val batch = batches.value.values.firstOrNull { song.id in it.waiting }
        val text = batch?.let { "${it.done + it.already + 1} of ${it.total} · ${song.title}" } ?: song.title
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(batch?.let { "Downloading ${it.name}" } ?: "Downloading")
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

    private fun notifyBatchFinished(b: Batch) {
        val parts = buildList {
            if (b.done > 0) add("${b.done} downloaded")
            if (b.already > 0) add("${b.already} already saved")
            if (b.failed.isNotEmpty()) add("${b.failed.size} failed")
        }
        notifyDone(if (b.failed.isEmpty()) "${b.name} downloaded" else "${b.name}: some songs failed", parts.joinToString(" · ").ifEmpty { "Nothing to download" })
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
