package com.watermelon.data.playback

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Raises quiet songs to about the level of the others. Uploads differ a lot: imported playlists
 * play whichever upload the search finds, and some of those are 10 dB or more quieter.
 * Songs are never made quieter, and a limiter keeps raised peaks from clipping.
 */
class SongLeveler(private val sampleRate: Int, private val channels: Int) {

    /** How many 100 ms blocks were heard at each whole dB from -[BINS] to 0. */
    private val heard = IntArray(BINS + 1)
    private var blocks = 0
    private var blockFrames = 0
    private var blockEnergy = 0.0
    private val framesPerBlock = max(1, sampleRate / 10)

    private var gainDb = 0f
    private var wantedDb = 0f
    private var gain = 1f
    private var limiter = 1f
    private val release = 1f - Math.exp(-1.0 / (0.15 * sampleRate)).toFloat()

    /** Loudness of the song so far in dB, or null until enough of it was heard. */
    fun loudness(): Float? = if (blocks < MIN_BLOCKS) null else measure()

    /** A new song. [known] = its loudness from an earlier play, so it is right from the first second. */
    fun startSong(known: Float?) {
        heard.fill(0); blocks = 0; blockFrames = 0; blockEnergy = 0.0
        wantedDb = known?.let(::boostFor) ?: 0f
        if (known != null) setGain(wantedDb)
    }

    /** Levels [count] samples (interleaved, 16-bit) of [samples] in place. */
    fun process(samples: ShortArray, count: Int) {
        var i = 0
        while (i + channels <= count) {
            var peak = 0f
            for (c in 0 until channels) {
                val v = samples[i + c] / 32768f
                blockEnergy += (v * v).toDouble()
                peak = max(peak, abs(v))
            }
            if (gain != 1f || limiter != 1f) {
                val loud = peak * gain
                limiter = if (loud * limiter > CEILING) CEILING / loud else min(1f, limiter + (1f - limiter) * release)
                if (limiter > 0.9999f) limiter = 1f
                val g = gain * limiter
                for (c in 0 until channels) samples[i + c] = (samples[i + c] * g).toInt().coerceIn(-32768, 32767).toShort()
            }
            if (++blockFrames == framesPerBlock) endBlock()
            i += channels
        }
    }

    private fun endBlock() {
        val db = 10 * log10(blockEnergy / (blockFrames.toDouble() * channels) + 1e-12)
        blockFrames = 0; blockEnergy = 0.0
        if (db > -BINS) { heard[(db + BINS).toInt().coerceIn(0, BINS)]++; blocks++ }
        if (blocks >= MIN_BLOCKS && blocks % 10 == 0) wantedDb = boostFor(measure())
        // Up slowly so it isn't noticed; down faster, for a loud part after a quiet start.
        if (gainDb != wantedDb) setGain(if (wantedDb > gainDb) min(wantedDb, gainDb + 0.15f) else max(wantedDb, gainDb - 0.6f))
    }

    private fun setGain(db: Float) { gainDb = db; gain = if (db == 0f) 1f else 10f.pow(db / 20f) }

    /** Average energy without the silent and very quiet parts (more than 10 dB under the average). */
    private fun measure(): Float {
        fun average(from: Double): Double {
            var energy = 0.0; var n = 0
            heard.forEachIndexed { bin, count ->
                val db = bin - BINS + 0.5
                if (count > 0 && db >= from) { energy += 10.0.pow(db / 10) * count; n += count }
            }
            return 10 * log10(energy / max(1, n) + 1e-12)
        }
        return average(average(-BINS.toDouble()) - 10).toFloat()
    }

    private fun boostFor(loudness: Float): Float = (TARGET_DB - loudness).coerceIn(0f, MAX_BOOST_DB).let { if (it < 1f) 0f else it }

    companion object {
        private const val BINS = 60
        private const val MIN_BLOCKS = 50
        private const val TARGET_DB = -10f
        private const val MAX_BOOST_DB = 10f
        private const val CEILING = 0.97f
    }
}
