package com.watermelon.data.listening

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Counts what the user does besides playing, per month, on the phone: searches, artist pages
 * opened, radio stations, likes, shares, playlists made. Uploaded with the listening data.
 */
@Singleton
class ActivityLog @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("activity_log", Context.MODE_PRIVATE)

    enum class Kind(val id: String) {
        SEARCH("search"), ARTIST_VIEW("artist_view"), RADIO("radio"), LIKE("like"),
        SHARE("share"), PLAYLIST_CREATE("playlist_create"), DOWNLOAD("download")
    }

    @Synchronized
    fun record(kind: Kind, key: String = "") {
        val k = key.trim().lowercase().take(120)
        val id = "${YearMonth.now()}|${kind.id}|$k"
        prefs.edit()
            .putInt("c:$id", prefs.getInt("c:$id", 0) + 1)
            .putString("t:$id", Instant.now().toString())
            .apply()
        prune()
    }

    /** This month's and last month's counts (older months were already uploaded). */
    fun uploadJson(): JsonElement {
        val months = setOf(YearMonth.now().toString(), YearMonth.now().minusMonths(1).toString())
        return buildJsonArray {
            prefs.all.keys.filter { it.startsWith("c:") }.forEach { full ->
                val (month, kind, key) = full.removePrefix("c:").split("|", limit = 3).let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
                if (month !in months) return@forEach
                add(buildJsonObject {
                    put("month", month); put("kind", kind); put("key", key)
                    put("count", prefs.getInt(full, 0))
                    prefs.getString("t:" + full.removePrefix("c:"), null)?.let { put("last_at", it) }
                })
            }
        }
    }

    /** Keep only the last 3 months on the phone. */
    private fun prune() {
        val keep = (0..2).map { YearMonth.now().minusMonths(it.toLong()).toString() }.toSet()
        val drop = prefs.all.keys.filter { k -> k.substringAfter(":").substringBefore("|") !in keep }
        if (drop.isNotEmpty()) prefs.edit().apply { drop.forEach(::remove) }.apply()
    }
}
