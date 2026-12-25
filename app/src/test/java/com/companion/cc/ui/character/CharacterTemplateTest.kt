package com.companion.cc.ui.character

import com.companion.cc.domain.model.ResponseStyle
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CharacterTemplateTest {
    @Test fun everyTemplateSuppliesRequiredTextAndSwitchingRespectsUserEdits() {
        for (option in CharacterTemplate.entries) {
            val filled = TemplateFields().applyTemplate(option.fields)
            assertTrue(filled.description.isNotBlank() && filled.backstory.isNotBlank())
            assertNotEquals(INITIAL_GREETING, filled.greeting)
            val edited = filled.copy(description = "我的介绍", rules = filled.rules.copy(responseStyle = ResponseStyle.ROMANTIC))
            val next = CharacterTemplate.entries.first { it != option }.fields
            val result = edited.applyTemplate(next, option.fields)
            assertEquals("我的介绍", result.description)
            assertEquals(ResponseStyle.ROMANTIC, result.rules.responseStyle)
            assertEquals(next.backstory, result.backstory)
            assertEquals(next.rhythm, result.rhythm)
            assertEquals(next.greeting, result.greeting)
        }
    }

    @Test fun characterCardReaderAllowsExactlyTwoMiBAndStopsOnFirstExcessChunk() = runBlocking {
        val limit = 2 * 1024 * 1024
        val bytes = ByteArray(limit + 2 * DEFAULT_BUFFER_SIZE) { 'x'.code.toByte() }
        assertEquals(limit, readCharacterCard(ByteArrayInputStream(bytes, 0, limit)).length)
        val input = ByteArrayInputStream(bytes)
        try {
            readCharacterCard(input)
            fail("too large")
        } catch (_: IllegalArgumentException) { }
        assertTrue(input.available() > 0)
    }
}
