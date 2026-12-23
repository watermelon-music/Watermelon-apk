package com.watermelon.data.repository

import com.watermelon.domain.model.LyricLine

/** Reads LRC, the usual format for timed lyrics: "[01:02.34] a line". */
object LrcParser {
    private val time = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val offset = Regex("(?i)^\\[offset:\\s*([+-]?\\d+)\\s*]")
    private val wordTime = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")
    private const val MIN_LINES = 3
    private const val MIN_PAUSE_MS = 5_000L

    /** Lines in singing order, or empty when the text isn't really timed. */
    fun parse(lrc: String): List<LyricLine> {
        var shiftMs = 0L
        val lines = mutableListOf<LyricLine>()
        for (raw in lrc.lines()) {
            val row = raw.trim()
            offset.find(row)?.let { shiftMs = it.groupValues[1].toLongOrNull() ?: 0L }
            // A repeated line can carry several times: "[00:10.00][01:10.00] chorus".
            val starts = mutableListOf<Long>()
            var end = 0
            while (true) {
                val m = time.matchAt(row, end) ?: break
                val (min, sec, fraction) = m.destructured
                starts += min.toLong() * 60_000 + sec.toLong() * 1_000 + fraction.padEnd(3, '0').toLong()
                end = m.range.last + 1
                while (end < row.length && row[end] == ' ') end++
            }
            if (starts.isEmpty()) continue
            val text = row.substring(end).replace(wordTime, "").replace(Regex("\\s+"), " ").trim()
            starts.forEach { lines += LyricLine(it, text) }
        }
        val ordered = lines
            // A positive offset means the words come earlier.
            .map { it.copy(startMs = (it.startMs - shiftMs).coerceAtLeast(0L)) }
            .sortedBy { it.startMs }
        val sung = ordered.filter { it.text.isNotEmpty() }
        // A pause counts only when it is long enough to notice; many files end every verse with a blank.
        val tidy = ordered.filterIndexed { i, line ->
            line.text.isNotEmpty() || (i > 0 && ordered[i - 1].text.isNotEmpty() &&
                sung.firstOrNull { it.startMs >= line.startMs }?.let { it.startMs - line.startMs >= MIN_PAUSE_MS } == true)
        }
        val timesDiffer = tidy.distinctBy { it.startMs }.size >= MIN_LINES
        return if (timesDiffer && tidy.count { it.text.isNotEmpty() } >= MIN_LINES) tidy else emptyList()
    }
}
