package com.watermelon.data.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Runs every song through [SongLeveler] and remembers how loud each one was. */
@OptIn(UnstableApi::class)
class LevelingAudioProcessor(context: Context) : BaseAudioProcessor() {

    private val known = context.getSharedPreferences("song_loudness", Context.MODE_PRIVATE)
    private val lock = Any()
    private var leveler: SongLeveler? = null
    private var songId: String? = null
    private var samples = ShortArray(0)

    /** Called by the player when it moves to another song. */
    fun onSong(id: String?) = synchronized(lock) {
        if (id == songId) return@synchronized
        remember()
        songId = id
        leveler?.startSong(loudnessOf(id))
    }

    private fun loudnessOf(id: String?): Float? = id?.takeIf(known::contains)?.let { known.getFloat(it, 0f) }

    private fun remember() {
        val id = songId ?: return
        val loudness = leveler?.loudness() ?: return
        known.edit().apply { if (known.all.size > MAX_SONGS) clear() }.putFloat(id, loudness).apply()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        // Anything but plain 16-bit sound is passed through untouched.
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val count = inputBuffer.remaining() / 2
        if (count == 0) return
        if (samples.size < count) samples = ShortArray(count)
        inputBuffer.asShortBuffer().get(samples, 0, count)
        inputBuffer.position(inputBuffer.limit())
        synchronized(lock) { leveler?.process(samples, count) }
        val out = replaceOutputBuffer(count * 2)
        out.asShortBuffer().put(samples, 0, count)
        out.limit(count * 2)
    }

    /** Also after a seek: the song keeps the level already found when the format is the same. */
    override fun onFlush() = synchronized(lock) {
        val format = inputAudioFormat
        if (format.encoding == C.ENCODING_PCM_16BIT && (leveler == null || format != levelerFormat)) {
            levelerFormat = format
            leveler = SongLeveler(format.sampleRate, format.channelCount).also { it.startSong(loudnessOf(songId)) }
        }
    }

    private var levelerFormat: AudioProcessor.AudioFormat? = null

    override fun onReset() = synchronized(lock) { remember(); leveler = null; levelerFormat = null }

    private companion object { const val MAX_SONGS = 3000 }
}
