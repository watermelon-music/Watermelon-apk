package com.watermelon.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsScriptPickerTest {

    private val hindi = "तुम ही हो\nअब तुम ही हो"
    private val roman = "Tum hi ho\nAb tum hi ho"

    @Test
    fun detectsScript() {
        assertTrue(LyricsScriptPicker.isMostlyLatin(roman))
        assertFalse(LyricsScriptPicker.isMostlyLatin(hindi))
        assertTrue(LyricsScriptPicker.isMostlyLatin("Shape of you, 123!"))
    }

    @Test
    fun prefersTheRomanizedVersion() {
        assertEquals(roman, LyricsScriptPicker.preferLatin(listOf(hindi, roman)))
        assertEquals(hindi, LyricsScriptPicker.preferLatin(listOf(hindi)))
    }

    @Test
    fun convertsOnlyNonLatinText() {
        val converted = LyricsScriptPicker.toEnglishLetters(hindi) { "tum hi ho\nab tum hi ho" }
        assertEquals("tum hi ho\nab tum hi ho", converted)
        assertEquals(roman, LyricsScriptPicker.toEnglishLetters(roman) { error("must not convert English") })
        // No converter available (older Android): keep the original rather than showing nothing.
        assertEquals(hindi, LyricsScriptPicker.toEnglishLetters(hindi) { null })
    }
}
