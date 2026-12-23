package com.watermelon.domain.repository

import com.watermelon.domain.model.Lyrics

interface LyricsRepository {
    suspend fun getLyrics(artist: String, title: String): Result<Lyrics>
}
