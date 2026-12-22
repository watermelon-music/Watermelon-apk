package com.watermelon.domain.repository

import com.watermelon.domain.model.YtDlpMetadata

interface UrlExtractorRepository {
    suspend fun extractAudioUrl(sourceUrl: String): Result<String>
    suspend fun extractMetadata(sourceUrl: String): Result<YtDlpMetadata>
    fun invalidateCache(sourceUrl: String)
    /** The YouTube video [sourceUrl] plays (after a search match), or null if not known yet. */
    fun videoIdFor(sourceUrl: String): String? = null
}
