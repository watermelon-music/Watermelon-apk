package com.watermelon.data.repository

/** Chooses and converts lyrics so they read in English letters when the user wants that. */
object LyricsScriptPicker {

    /** Share of letters that are Latin (a–z with accents), 0..1. Non-letters are ignored. */
    fun latinShare(text: String): Double {
        var letters = 0
        var latin = 0
        for (ch in text) {
            if (!ch.isLetter()) continue
            letters++
            if (Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.LATIN) latin++
        }
        return if (letters == 0) 1.0 else latin.toDouble() / letters
    }

    fun isMostlyLatin(text: String) = latinShare(text) >= 0.8

    /** Of several lyric versions of the same song, the one already in English letters, if any. */
    fun preferLatin(candidates: List<String>): String? =
        candidates.filter { it.isNotBlank() }.maxByOrNull { latinShare(it) }

    /**
     * Writes non-Latin lyrics in English letters (तुम ही हो → tum hi ho). Uses Android's ICU
     * transliterator, available from Android 10; older phones keep the original text.
     */
    fun toEnglishLetters(text: String, transliterate: (String) -> String? = ::icuTransliterate): String {
        if (isMostlyLatin(text)) return text
        return transliterate(text)?.takeIf { it.isNotBlank() } ?: text
    }

    private fun icuTransliterate(text: String): String? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return null
        return runCatching {
            val t = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII")
            text.lines().joinToString("\n") { line -> t.transliterate(line) }
        }.getOrNull()
    }
}
