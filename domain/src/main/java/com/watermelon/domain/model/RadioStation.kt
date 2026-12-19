package com.watermelon.domain.model

data class RadioStation(
    val stationuuid: String?,
    val name: String?,
    val url: String?,
    val urlResolved: String?,
    val homepage: String?,
    val favicon: String?,
    val country: String?,
    val countrycode: String?,
    val language: String?,
    val tags: String?,
    val bitrate: Int,
    val votes: Int
)

data class RadioCountry(
    val name: String,
    val stationcount: Int,
    /** ISO 3166-1 alpha-2, e.g. "IN"; empty if unknown. */
    val code: String = ""
) {
    /** Flag emoji built from the country code (regional indicator symbols), or a globe. */
    val flag: String
        get() = if (code.length == 2 && code.all { it in 'A'..'Z' }) {
            String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
        } else "\uD83C\uDF10"
}

data class RadioLanguage(
    val name: String,
    val stationcount: Int
)
