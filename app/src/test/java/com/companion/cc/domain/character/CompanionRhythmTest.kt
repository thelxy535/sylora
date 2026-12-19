package com.companion.cc.domain.character

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionRhythmTest {

    @Test
    fun nightOwlSleepWindowCrossesMidnight() {
        val rhythm = CompanionRhythm.nightOwl() // awake 10:00-02:00

        assertFalse(rhythm.isRestingAt(1f))
        assertTrue(rhythm.isRestingAt(2f))
        assertTrue(rhythm.isRestingAt(9f))
        assertFalse(rhythm.isRestingAt(10f))
    }

    @Test
    fun defaultRhythmSleepsAcrossMidnight() {
        val rhythm = CompanionRhythm() // awake 08:00-23:00

        assertTrue(rhythm.isRestingAt(23f))
        assertTrue(rhythm.isRestingAt(7f))
        assertFalse(rhythm.isRestingAt(8f))
        assertFalse(rhythm.isRestingAt(22f))
    }
}