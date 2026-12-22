package com.watermelon.domain.model

/** How lyrics are written on screen. */
enum class LyricsScript(val label: String, val description: String) {
    ENGLISH_LETTERS("English letters", "Hindi, Punjabi, Tamil and other lyrics in English letters (tum hi ho)"),
    ORIGINAL("Original script", "Lyrics as written, e.g. तुम ही हो");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.name == key } ?: ENGLISH_LETTERS
    }
}

/**
 * The language Watermelon leans towards for Radio and the Home screen.
 * [radioKey] is the radio-browser.info language name; [homeQuery] searches a "Top in <language>" row.
 */
enum class ContentLanguage(val label: String, val radioKey: String?, val homeQuery: String?) {
    ENGLISH("English", "english", null),
    HINDI("Hindi", "hindi", null),
    PUNJABI("Punjabi", "punjabi", "punjabi trending songs"),
    TAMIL("Tamil", "tamil", "tamil trending songs"),
    TELUGU("Telugu", "telugu", "telugu trending songs"),
    MARATHI("Marathi", "marathi", "marathi trending songs"),
    BENGALI("Bengali", "bengali", "bengali trending songs"),
    SPANISH("Spanish", "spanish", "musica en español tendencias"),
    KOREAN("Korean", "korean", "kpop trending songs"),
    JAPANESE("Japanese", "japanese", "jpop trending songs"),
    ALL("All languages", null, null);

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.name == key } ?: ENGLISH
    }
}
