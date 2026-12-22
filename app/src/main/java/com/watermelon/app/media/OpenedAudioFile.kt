package com.watermelon.app.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.watermelon.domain.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/** Turns an audio file opened with "Open with Watermelon" into a playable [Song]. */
object OpenedAudioFile {

    suspend fun toSong(context: Context, uri: Uri): Song? = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                ?: uri.lastPathSegment
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                    ?: displayName?.substringBeforeLast('.')
                    ?: "Audio file"
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: "Unknown artist"
                val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val id = Song.OPENED_FILE_PREFIX + uri.toString().hashCode().toUInt().toString(16)
                // Embedded cover art, saved to the cache so the player and notification can show it.
                val cover = retriever.embeddedPicture?.let { bytes ->
                    val file = File(context.cacheDir, "opened_art_$id.jpg".replace(':', '_'))
                    file.writeBytes(bytes)
                    Uri.fromFile(file).toString()
                }
                Song(
                    id = id,
                    title = title,
                    artistId = artist,
                    artistName = artist,
                    albumId = null,
                    albumName = album,
                    durationMs = duration,
                    coverUrl = cover,
                    audioUrl = uri.toString(),
                    genre = "",
                    releaseDate = ""
                )
            } finally {
                runCatching { retriever.release() }
            }
        }.onFailure { Timber.w(it, "Could not read opened audio file $uri") }.getOrNull()
    }
}
