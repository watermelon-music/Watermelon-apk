package com.watermelon.domain.importer

/**
 * Decides whether an imported YouTube item is a song. Playlists often mix in podcasts,
 * interviews, trailers, vlogs, shorts and hour-long mixes; those are left out of imports and
 * can be cleaned out of existing playlists.
 *
 * Matching is on whole words so song titles like "Scenery", "Codeine" or "Goalkeeper" stay.
 * Devotional music (bhajans, kirtans, gospel) counts as music.
 */
object MusicFilter {
    /** Shorter than this is a Short / clip / intro, not a song. */
    const val MIN_DURATION_MS = 40_000L
    /** Longer than this is a mix, a full album or a talk. */
    const val MAX_DURATION_MS = 15 * 60_000L

    private val nonMusicPhrases = listOf(
        // talk
        "podcast", "episode", "ep", "full episode", "interview", "interviews", "talk show", "q&a", "q & a",
        "lecture", "speech", "audiobook", "audio book", "stand up", "standup", "stand-up", "comedy special",
        "ted talk", "sermon", "debate", "press conference",
        // video / tv
        "trailer", "official trailer", "teaser trailer", "full movie", "movie review", "behind the scenes",
        "making of", "documentary", "web series", "news", "breaking news", "live stream", "livestream",
        "highlights", "match highlights", "vlog", "unboxing", "tutorial", "how to", "review", "reaction",
        "reacts", "reacting", "prank", "challenge", "asmr", "mukbang", "gameplay", "walkthrough",
        "let's play", "lets play", "shorts", "#shorts", "compilation", "funny moments", "meme", "memes",
        "explained", "analysis", "breakdown"
    )

    private val phraseRegex = Regex(
        nonMusicPhrases.joinToString("|", prefix = "(?<![\\p{L}\\p{N}])(?:", postfix = ")(?![\\p{L}\\p{N}])") {
            Regex.escape(it)
        },
        RegexOption.IGNORE_CASE
    )

    /** Why this item isn't a song, or null if it looks like one. [durationMs] 0 = unknown. */
    fun nonMusicReason(title: String, durationMs: Long = 0L): String? {
        if (durationMs in 1 until MIN_DURATION_MS) return "too short"
        if (durationMs > MAX_DURATION_MS) return "too long"
        phraseRegex.find(title)?.let { return "\"${it.value.lowercase()}\"" }
        return null
    }

    fun isMusic(title: String, durationMs: Long = 0L): Boolean = nonMusicReason(title, durationMs) == null
}
