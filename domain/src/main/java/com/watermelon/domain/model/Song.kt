package com.watermelon.domain.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

@Serializable
@Parcelize
data class Song(
    val id: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val albumId: String?,
    val albumName: String?,
    val durationMs: Long,
    val coverUrl: String?,
    val audioUrl: String?,
    val genre: String?,
    val releaseDate: String?
) : Parcelable {
    /** An audio file on this phone (opened with Watermelon or imported): private, never synced. */
    val isOpenedFile: Boolean get() = id.startsWith(OPENED_FILE_PREFIX)

    companion object {
        const val OPENED_FILE_PREFIX = "openedfile:"
    }
}
