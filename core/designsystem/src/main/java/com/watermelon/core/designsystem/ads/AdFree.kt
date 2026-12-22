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
    const val VIDEOS_REQUIRED = 3
    const val PASS_DURATION_MS = 60 * 60 * 1000L
    /** Videos watched toward a pass are kept this long, so leaving halfway doesn't lose them. */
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
    /** Rewarded videos watched toward the next pass (0..[VIDEOS_REQUIRED]). */
    val videosWatched: StateFlow<Int> = _videosWatched.asStateFlow()

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        setUntil(prefs.getLong(KEY_UNTIL, 0L))
        val watchedAt = prefs.getLong(KEY_WATCHED_AT, 0L)
        _videosWatched.value = if (System.currentTimeMillis() - watchedAt < PROGRESS_TTL_MS) prefs.getInt(KEY_WATCHED, 0) else 0
    }

    fun isActive(): Boolean = System.currentTimeMillis() < _until.value

    /** Records one completed rewarded video; the third one starts (or extends) a 1-hour pass. */
    fun onVideoRewarded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val watched = _videosWatched.value + 1
        android.util.Log.i("AdFree", "video rewarded: $watched of $VIDEOS_REQUIRED")
        if (watched >= VIDEOS_REQUIRED) {
            val start = maxOf(System.currentTimeMillis(), _until.value)
            val newUntil = start + PASS_DURATION_MS
            prefs.edit().putLong(KEY_UNTIL, newUntil).putInt(KEY_WATCHED, 0).apply()
            _videosWatched.value = 0
            setUntil(newUntil)
        } else {
            prefs.edit().putInt(KEY_WATCHED, watched).putLong(KEY_WATCHED_AT, System.currentTimeMillis()).apply()
            _videosWatched.value = watched
        }
    }

    private fun setUntil(value: Long) {
        _until.value = value
        val remaining = value - System.currentTimeMillis()
        _active.value = remaining > 0
        expiryJob?.cancel()
        if (remaining > 0) {
            expiryJob = scope.launch {
                delay(remaining)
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
