package com.watermelon.domain.importer

/** Profile usernames typed by people: "@riya_12", "riya.music", "Riya Sharma" (spaces are allowed). */
object Usernames {
    private val pattern = Regex("^[\\p{L}\\p{N}_.\\-]+( [\\p{L}\\p{N}_.\\-]+){0,3}$")

    fun looksLikeUsername(text: String): Boolean = clean(text).let { it.length in 2..30 && pattern.matches(it) }

    fun clean(text: String): String = text.trim().removePrefix("@").trim()
}
