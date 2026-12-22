package com.watermelon.data.repository

import com.watermelon.data.remote.lyrics.LrclibResult
import com.watermelon.data.remote.lyrics.LyricsApi
import com.watermelon.domain.repository.LyricsRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LyricsRepositoryImpl @Inject constructor(
    private val api: LyricsApi,
    private val languageSettings: com.watermelon.data.settings.LanguageSettings
) : LyricsRepository {

    override suspend fun getLyrics(artist: String, title: String): Result<String> = runCatching {
        // YouTube titles look like "Kesariya - Brahmāstra | Ranbir Kapoor | Pritam | Arijit Singh | 4K"
        // and the uploader is often a label ("Sony Music India"); LRCLIB finds nothing for that.
        // Try cleaned (title, artist) guesses, most specific first, and only accept a result whose
        // track name matches the title we asked for.
        val guess = SongTitleCleaner.guess(artist, title)
        val attempts = buildList<Pair<String, suspend () -> List<LrclibResult>>> {
            for (t in guess.titles) for (a in guess.artists) add(t to { api.searchLyrics(trackName = t, artistName = a) })
            for (t in guess.titles) add(t to { api.searchLyrics(trackName = t) })
        }.take(MAX_ATTEMPTS)

        for ((wantedTitle, attempt) in attempts) {
            val results = runCatching { attempt() }.getOrDefault(emptyList())
                .filter { SongTitleCleaner.sameTitle(it.trackName, wantedTitle) }
            val texts = results.mapNotNull { r ->
                r.plainLyrics?.takeIf { it.isNotBlank() } ?: r.syncedLyrics?.takeIf { it.isNotBlank() }?.let(::stripTimestamps)
            }
            if (texts.isNotEmpty()) {
                return@runCatching when (languageSettings.lyricsScript.value) {
                    // LRCLIB often has both a romanized and a native-script version: prefer the
                    // romanized one, and convert the rest to English letters.
                    com.watermelon.domain.model.LyricsScript.ENGLISH_LETTERS ->
                        LyricsScriptPicker.toEnglishLetters(LyricsScriptPicker.preferLatin(texts)!!)
                    com.watermelon.domain.model.LyricsScript.ORIGINAL ->
                        texts.minBy { LyricsScriptPicker.latinShare(it) }
                }
            }
        }
        throw IllegalStateException("No lyrics found")
    }

    /** "[00:12.34] line" -> "line" for results that only have synced lyrics. */
    private fun stripTimestamps(synced: String): String =
        synced.lines().joinToString("\n") { it.replace(Regex("^\\[[0-9:.]+]\\s*"), "") }.trim()

    private companion object {
        const val MAX_ATTEMPTS = 8
    }
}

/** Turns YouTube-style song titles into plausible (title, artist) candidates for lookups. */
object SongTitleCleaner {
    data class Guess(val titles: List<String>, val artists: List<String>)

    private val bracketNoise = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val trailingNoise = Regex("(?i)\\s*(official (music )?video|official audio|lyrics?( video)?|full (video )?song|4k|hd)\\s*$")
    private val featuring = Regex("(?i)\\s+(ft|feat|featuring)\\.?\\s.*$")
    private val labelLike = Regex(
        "(?i)(vevo|- topic|records|\\bmusic\\b|official|t-series|sony|zee|saregama|tips|\\blabel\\b|entertainment|films?|studios?)"
    )

    fun guess(artist: String, title: String): Guess {
        val parts = title.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        val head = parts.firstOrNull().orEmpty()
            .replace(bracketNoise, "").replace(trailingNoise, "").replace(featuring, "").trim()
        val channel = artist.removeSuffix(" - Topic").replace(Regex("(?i)vevo$"), "").trim()

        val titles = mutableListOf<String>()
        val artists = mutableListOf<String>()
        if (head.contains(" - ")) {
            val (left, right) = head.split(" - ", limit = 2).map { it.trim() }
            // "Song - Movie" (common for Indian labels) and "Artist - Song" (common for VEVO etc.)
            titles += left; titles += right
            artists += left
        } else {
            titles += head
        }
        if (!labelLike.containsMatchIn(channel)) artists.add(0, channel)
        // Names listed after "|" ("Pritam | Arijit Singh") are often the singers.
        parts.drop(1).map { it.replace(bracketNoise, "").trim() }
            .filter { it.split(' ').size in 1..4 && !labelLike.containsMatchIn(it) && !it.contains(Regex("(?i)\\b(4k|hd|lyrics?)\\b")) }
            .flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { artists += it }

        return Guess(
            titles = titles.filter { it.isNotBlank() }.distinct(),
            artists = artists.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.take(4)
        )
    }

    fun sameTitle(found: String?, wanted: String): Boolean {
        fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
        val f = norm(found.orEmpty())
        val w = norm(wanted)
        return f.isNotEmpty() && w.isNotEmpty() && (f == w || f.startsWith(w) || w.startsWith(f))
    }
}
