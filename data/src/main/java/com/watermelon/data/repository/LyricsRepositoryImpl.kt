package com.watermelon.data.repository

import com.watermelon.data.remote.lyrics.LrclibResult
import com.watermelon.data.remote.lyrics.LyricsApi
import com.watermelon.domain.model.LyricLine
import com.watermelon.domain.model.Lyrics
import com.watermelon.domain.model.LyricsScript
import com.watermelon.domain.model.TimedLyrics
import com.watermelon.domain.repository.LyricsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class LyricsRepositoryImpl @Inject constructor(
    private val api: LyricsApi,
    private val languageSettings: com.watermelon.data.settings.LanguageSettings
) : LyricsRepository {

    override suspend fun getLyrics(artist: String, title: String): Result<Lyrics> = try {
        Result.success(find(artist, title) ?: throw IllegalStateException("No lyrics found"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun find(artist: String, title: String): Lyrics? {
        // YouTube titles look like "Kesariya - Brahmāstra | Ranbir Kapoor | Pritam | Arijit Singh | 4K"
        // and the uploader is often a label ("Sony Music India"); LRCLIB finds nothing for that.
        // Try cleaned (title, artist) guesses, most specific first, and only accept a result whose
        // track name matches the title we asked for.
        val guess = SongTitleCleaner.guess(artist, title)
        val withArtist = guess.titles.flatMap { t -> guess.artists.map { a -> t to a } }
        var plainOnly: Lyrics? = null
        var triesForTiming = 0
        for ((t, a) in withArtist.take(MAX_ATTEMPTS)) {
            if (plainOnly != null && ++triesForTiming > 2) break
            val found = search(t, a) ?: continue
            // Words without times are kept in case no other guess has timed ones.
            if (found.timed.isNotEmpty()) return found
            if (plainOnly == null) plainOnly = found
        }
        if (plainOnly != null) return plainOnly
        // The title alone can be another artist's song, so only when nothing else was found.
        for (t in guess.titles.take((MAX_ATTEMPTS - withArtist.size).coerceAtLeast(0))) search(t, null)?.let { return it }
        return null
    }

    private suspend fun search(title: String, artist: String?): Lyrics? {
        val results = try {
            api.searchLyrics(trackName = title, artistName = artist)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Lyrics search failed")
            return null
        }
        // Reading and converting twenty versions is too much for the main thread.
        return withContext(Dispatchers.Default) {
            toLyrics(results.filter { SongTitleCleaner.sameTitle(it.trackName, title) }, languageSettings.lyricsScript.value)
        }
    }

    internal fun toLyrics(results: List<LrclibResult>, script: LyricsScript): Lyrics? {
        class Version(val durationMs: Long, val lines: List<LyricLine>, val plain: String)

        val versions = results.mapNotNull { r ->
            val lines = r.syncedLyrics?.takeIf { it.isNotBlank() }?.let(LrcParser::parse).orEmpty()
            val plain = r.plainLyrics?.takeIf { it.isNotBlank() }
                ?: lines.joinToString("\n") { it.text }.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            Version(((r.duration ?: 0.0) * 1000).toLong(), lines, plain)
        }
        if (versions.isEmpty()) return null

        // LRCLIB often has both a romanized and a native-script version: prefer the one the user
        // wants, and convert the rest to English letters if that is what they chose.
        val english = script == LyricsScript.ENGLISH_LETTERS
        fun written(text: String) = if (english) LyricsScriptPicker.toEnglishLetters(text) else text
        val shares = versions.associateWith { LyricsScriptPicker.latinShare(it.plain) }
        val best = if (english) shares.values.max() else shares.values.min()
        val timed = versions.filter { it.lines.isNotEmpty() && it.durationMs > 0 }
            .map { it to (abs(shares.getValue(it) - best) <= SAME_SCRIPT) }
            .distinctBy { (v, preferred) -> v.durationMs / 1000 to preferred }
            .map { (v, preferred) ->
                val texts = written(v.lines.joinToString("\n") { it.text }).split("\n")
                TimedLyrics(
                    durationMs = v.durationMs,
                    lines = if (texts.size == v.lines.size) v.lines.mapIndexed { i, l -> l.copy(text = texts[i]) } else v.lines,
                    preferred = preferred
                )
            }
        return Lyrics(text = written(versions.first { shares.getValue(it) == best }.plain), timed = timed)
    }

    private companion object {
        const val MAX_ATTEMPTS = 8
        /** Versions whose share of Latin letters differs less than this are in the same script. */
        const val SAME_SCRIPT = 0.2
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
