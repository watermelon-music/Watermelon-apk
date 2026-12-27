package com.watermelon.domain.autoplay

import com.watermelon.domain.model.Song

interface TransitionTracker {
    suspend fun recordPlayStart(song: Song, source: String = "")
    suspend fun clearAll()
}