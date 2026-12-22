package com.watermelon.data.local.phone

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.watermelon.domain.model.Song
import timber.log.Timber
import java.io.File

/** Reads title, artist, album, length and embedded cover from an audio file on the phone. */
object LocalAudioReader {

    /** A stable id for a file on this phone; [Song.isOpenedFile] keeps it private. */
    fun idFor(uri: Uri): String = Song.OPENED_FILE_PREFIX + uri.toString().hashCode().toUInt().toString(16)

    /** Blocking; call off the main thread. Null if the file can't be read. */
    fun read(context: Context, uri: Uri): Song? = runCatching {
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val fileTitle = displayName?.substringAfterLast('/')?.substringBeforeLast('.')
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                ?: fileTitle ?: "Audio file"
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: "Unknown artist"
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val id = idFor(uri)
            // Saved in app storage (not cache) so covers survive for playlists kept on the phone.
            val cover = retriever.embeddedPicture?.let { bytes ->
                val dir = File(context.filesDir, "phone_art").apply { mkdirs() }
                val file = File(dir, id.replace(':', '_') + ".jpg")
                if (!file.exists()) file.writeBytes(bytes)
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
    }.onFailure { Timber.w(it, "Could not read audio file $uri") }.getOrNull()
}
