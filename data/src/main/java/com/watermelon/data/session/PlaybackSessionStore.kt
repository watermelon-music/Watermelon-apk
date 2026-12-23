package com.watermelon.data.session

import android.content.Context
import com.watermelon.domain.model.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The last playing queue, song and position, kept on the phone so closing the app by mistake
 * (swiping it away) doesn't lose what you were listening to. Cleared when another account signs in.
 */
@Singleton
class PlaybackSessionStore @Inject constructor(@ApplicationContext context: Context) {

    @Serializable
    data class Session(
        val queue: List<Song>,
        val index: Int,
        val positionMs: Long,
        val playingFrom: String? = null,
        val savedAt: Long = System.currentTimeMillis()
    ) {
        val current: Song? get() = queue.getOrNull(index)
    }

    private val prefs = context.getSharedPreferences("playback_session", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var lastQueueKey: String? = null

    fun save(queue: List<Song>, index: Int, positionMs: Long, playingFrom: String?) {
        if (queue.isEmpty() || index !in queue.indices) return
        // Keep it small: up to 100 songs around the current one.
        val from = (index - 20).coerceAtLeast(0)
        val window = queue.subList(from, minOf(queue.size, from + 100))
        val session = Session(window, index - from, positionMs.coerceAtLeast(0), playingFrom)
        runCatching {
            val edit = prefs.edit()
            // Re-encode the queue only when it changed; the position is saved every few seconds.
            val key = window.joinToString(",") { it.id }
            if (key != lastQueueKey) {
                edit.putString(KEY_QUEUE, json.encodeToString(window))
                lastQueueKey = key
            }
            edit.putInt(KEY_INDEX, session.index)
                .putLong(KEY_POSITION, session.positionMs)
                .putString(KEY_FROM, playingFrom)
                .putLong(KEY_SAVED_AT, session.savedAt)
                .apply()
        }.onFailure { Timber.w(it, "Saving playback session failed") }
    }

    fun load(): Session? = runCatching {
        val queue = json.decodeFromString<List<Song>>(prefs.getString(KEY_QUEUE, null) ?: return null)
        val index = prefs.getInt(KEY_INDEX, 0)
        if (queue.isEmpty() || index !in queue.indices) return null
        lastQueueKey = queue.joinToString(",") { it.id }
        Session(queue, index, prefs.getLong(KEY_POSITION, 0), prefs.getString(KEY_FROM, null), prefs.getLong(KEY_SAVED_AT, 0))
    }.onFailure { Timber.w(it, "Reading playback session failed") }.getOrNull()

    fun clear() {
        lastQueueKey = null
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_QUEUE = "queue"
        const val KEY_INDEX = "index"
        const val KEY_POSITION = "position"
        const val KEY_FROM = "playing_from"
        const val KEY_SAVED_AT = "saved_at"
    }
}
