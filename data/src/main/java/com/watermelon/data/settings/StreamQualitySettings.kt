package com.watermelon.data.settings

import android.content.Context
import android.net.ConnectivityManager
import com.watermelon.domain.model.StreamQuality
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import javax.inject.Inject
import javax.inject.Singleton

/** The user's streaming quality choice, and how it picks a YouTube audio stream. */
@Singleton
class StreamQualitySettings @Inject constructor(@ApplicationContext private val context: Context) {

    private val prefs = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private val _quality = MutableStateFlow(StreamQuality.fromKey(prefs.getString(KEY, null)))
    val quality: StateFlow<StreamQuality> = _quality.asStateFlow()

    fun set(quality: StreamQuality) {
        prefs.edit().putString(KEY, quality.name).apply()
        _quality.value = quality
    }

    /** The quality to use right now: AUTO becomes HIGH on unmetered networks, MEDIUM otherwise. */
    fun effective(): StreamQuality = when (val q = _quality.value) {
        StreamQuality.AUTO -> {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            if (cm != null && !cm.isActiveNetworkMetered) StreamQuality.HIGH else StreamQuality.MEDIUM
        }
        else -> q
    }

    companion object {
        private const val KEY = "stream_quality"

        /** Picks the stream for [quality] from progressive audio [streams]. Bitrates are in kbps. */
        fun pick(streams: List<AudioStream>, quality: StreamQuality): AudioStream? {
            val known = streams.filter { it.averageBitrate > 0 }
            if (known.isEmpty()) return streams.firstOrNull()
            val m4aFirst = compareBy<AudioStream> { if (it.format == MediaFormat.M4A) 0 else 1 }
            return when (quality) {
                StreamQuality.LOW ->
                    known.sortedWith(compareBy<AudioStream> { it.averageBitrate }.then(m4aFirst)).first()
                StreamQuality.MEDIUM ->
                    known.filter { it.averageBitrate <= 100 }
                        .sortedWith(compareByDescending<AudioStream> { it.averageBitrate }.then(m4aFirst)).firstOrNull()
                        ?: known.minBy { it.averageBitrate }
                StreamQuality.HIGH, StreamQuality.AUTO ->
                    known.filter { it.averageBitrate <= 170 }
                        .sortedWith(compareByDescending<AudioStream> { it.averageBitrate }.then(m4aFirst)).firstOrNull()
                        ?: known.minBy { it.averageBitrate }
                StreamQuality.MAXIMUM ->
                    known.sortedWith(compareByDescending<AudioStream> { it.averageBitrate }.then(m4aFirst)).first()
            }
        }
    }
}
