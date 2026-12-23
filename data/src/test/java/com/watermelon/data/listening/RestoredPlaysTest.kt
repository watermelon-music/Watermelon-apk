package com.watermelon.data.listening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoredPlaysTest {
    @Test fun `rebuilt plays are recognised and never uploaded again`() {
        val eightAm = 1_766_457_000_000L // a whole minute
        for (i in 0..20) assertTrue(RestoredPlays.isRestored(RestoredPlays.restoredTime(eightAm, i)))
    }

    @Test fun `plays heard here are never taken for rebuilt ones`() {
        assertFalse(RestoredPlays.isRestored(RestoredPlays.realTime(1_766_457_000_000L)))
        val usual = 1_766_457_012_345L
        assertEquals(usual, RestoredPlays.realTime(usual))
        assertFalse(RestoredPlays.isRestored(usual))
    }
}
