package com.watermelon.core.designsystem.ads

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Time-limited ad-free pass, earned by watching rewarded videos. Every place that shows an
 * ad checks [active] (or [rememberAdFree]) alongside the user's premium plan.
 */
object AdFree {
    /** Videos offered in one go on the "Go ad-free" sheet (3 × 10 min = 30 min). */
    const val SUGGESTED_VIDEOS = 3
    /** Ad-free time earned by each rewarded video; videos stack. */
    const val MINUTES_PER_VIDEO = 10
    private const val MS_PER_VIDEO = MINUTES_PER_VIDEO * 60 * 1000L
    /** The sheet's "x of 3" count resets after this long without a video. */
    private const val PROGRESS_TTL_MS = 30 * 60 * 1000L

    private const val PREFS = "ad_free"
    private const val KEY_UNTIL = "until"
    private const val KEY_WATCHED = "watched"
    private const val KEY_WATCHED_AT = "watched_at"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var expiryJob: Job? = null

    private val _until = MutableStateFlow(0L)
    /** End of the current pass (epoch ms); in the past when there is none. */
    val until: StateFlow<Long> = _until.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _videosWatched = MutableStateFlow(0)
    /** Rewarded videos watched in the current run (for the sheet's progress). */
    val videosWatched: StateFlow<Int> = _videosWatched.asStateFlow()

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        setUntil(prefs.getLong(KEY_UNTIL, 0L))
        val watchedAt = prefs.getLong(KEY_WATCHED_AT, 0L)
        _videosWatched.value = if (System.currentTimeMillis() - watchedAt < PROGRESS_TTL_MS) prefs.getInt(KEY_WATCHED, 0) else 0
    }

    fun isActive(): Boolean = System.currentTimeMillis() < _until.value

    /** Records one completed rewarded video: adds [MINUTES_PER_VIDEO] minutes of ad-free time. */
    fun onVideoRewarded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val watched = _videosWatched.value + 1
        val newUntil = maxOf(System.currentTimeMillis(), _until.value) + MS_PER_VIDEO
        prefs.edit()
            .putLong(KEY_UNTIL, newUntil)
            .putInt(KEY_WATCHED, watched)
            .putLong(KEY_WATCHED_AT, System.currentTimeMillis())
            .apply()
        _videosWatched.value = watched
        setUntil(newUntil)
    }

    private fun setUntil(value: Long) {
        _until.value = value
        val remaining = value - System.currentTimeMillis()
        _active.value = remaining > 0
        expiryJob?.cancel()
        if (remaining > 0) {
            expiryJob = scope.launch {
                // Short steps: one long delay stops counting while the phone sleeps, which left the
                // pass "active" on screen after isActive() had ended.
                while (isActive()) delay((value - System.currentTimeMillis()).coerceIn(1L, 15_000L))
                _active.value = false
            }
        }
    }
}

/** True while an ad-free pass is running; recomposes when it starts or ends. */
@Composable
fun rememberAdFree(): Boolean {
    val active by AdFree.active.collectAsState()
    return active
}
