package com.watermelon.domain.importer

/** Profile usernames typed by people: "@riya_12", "riya.music". */
object Usernames {
    private val pattern = Regex("^@?[A-Za-z0-9_.]{2,30}$")

    fun looksLikeUsername(text: String): Boolean = pattern.matches(text.trim())

    fun clean(text: String): String = text.trim().removePrefix("@")
}
