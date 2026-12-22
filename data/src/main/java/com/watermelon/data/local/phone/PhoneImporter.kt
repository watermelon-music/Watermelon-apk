package com.watermelon.data.local.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a phone import: the songs, how many were files on the phone, and how many were matched online. */
data class PhoneImport(val name: String, val songs: List<Song>, val onPhone: Int, val online: Int, val missing: Int)

/** Builds playlists from audio files or playlist files (.m3u / .m3u8 / .pls) on the phone. */
@Singleton
class PhoneImporter @Inject constructor(@ApplicationContext private val context: Context) {

    private companion object {
        const val MAX_ENTRIES = 1000
    }

    /** Songs from audio files the user picked; keeps read access so they still play after a restart. */
    suspend fun fromAudioFiles(uris: List<Uri>): PhoneImport = withContext(Dispatchers.IO) {
        val songs = uris.take(MAX_ENTRIES).mapNotNull { uri ->
            keepAccess(uri)
            LocalAudioReader.read(context, uri)
        }
        PhoneImport(name = "From my phone", songs = songs, onPhone = songs.size, online = 0, missing = uris.size - songs.size)
    }

    /**
     * Songs from a playlist file. Each entry is looked up among the phone's music (needs the
     * music permission); entries not on the phone are matched online by their title.
     */
    suspend fun fromPlaylistFile(uri: Uri): PhoneImport = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: throw IllegalStateException("Couldn't read that playlist file")
        val name = displayName(uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Playlist from my phone"
        val entries = PlaylistFileParser.parse(text).take(MAX_ENTRIES)
        if (entries.isEmpty()) throw IllegalStateException("No songs found in that playlist file")
        val canReadMusic = hasMusicPermission()
        var onPhone = 0
        var online = 0
        var missing = 0
        val songs = entries.mapNotNull { entry ->
            val local = if (canReadMusic) findOnPhone(entry.fileName)?.let { LocalAudioReader.read(context, it) } else null
            when {
                local != null -> { onPhone++; local }
                entry.searchText.isNotBlank() -> {
                    online++
                    val (artist, title) = entry.artistAndTitle()
                    Song(
                        id = "m3u_" + entry.searchText.lowercase().hashCode().toUInt().toString(16),
                        title = title,
                        artistId = artist,
                        artistName = artist,
                        albumId = null,
                        albumName = null,
                        durationMs = entry.durationSec?.times(1000L) ?: 0L,
                        coverUrl = null,
                        audioUrl = PlaylistLinks.YT_SEARCH_PREFIX + entry.searchText,
                        genre = "",
                        releaseDate = ""
                    )
                }
                else -> { missing++; null }
            }
        }
        if (songs.isEmpty()) throw IllegalStateException("None of the songs in that playlist file could be found")
        PhoneImport(name = name, songs = songs, onPhone = onPhone, online = online, missing = missing)
    }

    fun hasMusicPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun keepAccess(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { Timber.w(it, "No lasting access to $uri; it will play while the app stays open") }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** The phone's own copy of [fileName] (MediaStore), or null. */
    private fun findOnPhone(fileName: String?): Uri? {
        if (fileName.isNullOrBlank()) return null
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ?",
                arrayOf(fileName),
                null
            )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null }
        }.getOrNull()
    }
}

/** Parses M3U / M3U8 / PLS playlist files. */
object PlaylistFileParser {

    data class Entry(val location: String, val title: String?, val durationSec: Long?) {
        /** "Song.mp3" from "C:\Music\Song.mp3", "../Song.mp3" or "file:///sdcard/Song.mp3". */
        val fileName: String?
            get() = location.takeUnless { it.startsWith("http://") || it.startsWith("https://") }
                ?.replace('\\', '/')?.substringAfterLast('/')
                ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
                ?.takeIf { it.isNotBlank() }

        /** What to search for online: the #EXTINF title, else the file name without its extension. */
        val searchText: String
            get() = (title ?: fileName?.substringBeforeLast('.'))
                .orEmpty().replace('_', ' ').replace(Regex("\\s+"), " ").trim()

        /** "Artist - Title" -> (Artist, Title); otherwise ("Unknown artist", text). */
        fun artistAndTitle(): Pair<String, String> {
            val parts = searchText.split(" - ", limit = 2)
            return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) parts[0].trim() to parts[1].trim()
            else "Unknown artist" to searchText
        }
    }

    fun parse(text: String): List<Entry> {
        val lines = text.removePrefix("\uFEFF").lines().map { it.trim() }.filter { it.isNotEmpty() }
        return if (lines.firstOrNull()?.equals("[playlist]", ignoreCase = true) == true) parsePls(lines) else parseM3u(lines)
    }

    private fun parseM3u(lines: List<String>): List<Entry> {
        val out = mutableListOf<Entry>()
        var title: String? = null
        var duration: Long? = null
        for (line in lines) {
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val info = line.substringAfter(':', "")
                    duration = info.substringBefore(',').trim().split(' ').firstOrNull()?.toLongOrNull()?.takeIf { it > 0 }
                    title = info.substringAfter(',', "").trim().takeIf { it.isNotBlank() }
                }
                line.startsWith("#") -> Unit
                else -> {
                    out += Entry(line, title, duration)
                    title = null
                    duration = null
                }
            }
        }
        return out
    }

    private fun parsePls(lines: List<String>): List<Entry> {
        val values = lines.mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }.toMap()
        return generateSequence(1) { it + 1 }
            .takeWhile { values.containsKey("file$it") }
            .map { i -> Entry(values.getValue("file$i"), values["title$i"]?.takeIf { it.isNotBlank() }, values["length$i"]?.toLongOrNull()?.takeIf { it > 0 }) }
            .toList()
    }
}
