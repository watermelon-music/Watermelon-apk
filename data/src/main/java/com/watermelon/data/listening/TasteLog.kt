package com.watermelon.data.listening

import android.content.Context
import com.watermelon.data.local.dao.ListeningLogDao
import com.watermelon.data.repository.Heard
import com.watermelon.data.repository.TasteSignals
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** The plays that song suggestions learn from: this phone's listening log, read on the phone. */
@Singleton
class TasteLog @Inject constructor(
    @ApplicationContext context: Context,
    private val listeningLog: ListeningLogDao
) {
    private val prefs = context.getSharedPreferences("taste_log", Context.MODE_PRIVATE)

    internal suspend fun plays(): List<Heard> = runCatching {
        val from = maxOf(System.currentTimeMillis() - TasteSignals.KEEP_DAYS * 86_400_000L, prefs.getLong(KEY_FORGET_BEFORE, 0L))
        ListeningStats.mergePieces(listeningLog.since(from).map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) })
            .map { Heard(it.songId, it.artist, it.listenedMs, it.playedAt, exactTime = !RestoredPlays.isRestored(it.playedAt)) }
    }.onFailure { Timber.w(it, "Reading plays for suggestions failed") }.getOrDefault(emptyList())

    /** Songs skipped lately and not heard since. */
    suspend fun skippedIds(): Set<String> =
        TasteSignals.of("", plays(), emptySet(), System.currentTimeMillis()).skips.filterValues { it >= 0.5 }.keys

    /** "Clear history": suggestions start over; stats and the Recap keep their plays. */
    fun forget() = prefs.edit().putLong(KEY_FORGET_BEFORE, System.currentTimeMillis()).apply()

    /** Another account: its own plays (also the ones restored from the cloud) count again. */
    fun reset() = prefs.edit().clear().apply()

    private companion object { const val KEY_FORGET_BEFORE = "forget_before" }
}
