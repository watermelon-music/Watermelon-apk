package com.watermelon.data.remote.youtube

import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * The last few YouTube StreamInfos fetched for playback. The player's extractor already
 * downloads this page to find the audio; the "About the artist" card and "Up next"
 * recommendations read it from here instead of fetching it a second time.
 */
object StreamInfoCache {
    private const val MAX = 30
    private val map = object : LinkedHashMap<String, StreamInfo>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamInfo>?) = size > MAX
    }

    @Synchronized fun get(videoId: String): StreamInfo? = map[videoId]
    @Synchronized fun put(videoId: String, info: StreamInfo) { map[videoId] = info }
}
