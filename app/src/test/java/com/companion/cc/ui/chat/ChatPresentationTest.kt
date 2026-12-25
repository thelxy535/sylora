package com.companion.cc.ui.chat

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatPresentationTest {
    @Test fun recallRequiresBothTheActiveAccountAndCharacter() {
        val trace = MemoryRetrievalTraceReference("reader", "star", "record")
        assertNull(trace.forChat(null, "star"))
        assertNull(trace.forChat("another-reader", "star"))
        assertNull(trace.forChat("reader", "other"))
        assertEquals("record", trace.forChat("reader", "star")?.traceId)
    }

    @Test fun messageDividersUseLocalDatesEvenAcrossNewYear() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.of(2026, 1, 1)
        fun label(utc: String) = formatTime(Instant.parse(utc).toEpochMilli(), zone, today)
        assertEquals("今天  00:01", label("2025-12-31T16:01:00Z"))
        assertEquals("昨天  23:59", label("2025-12-31T15:59:00Z"))
        assertEquals("2025-12-30  10:15", label("2025-12-30T02:15:00Z"))
    }
}
