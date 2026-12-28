package com.companion.cc.domain.character

import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class PrivateEndocrineTest {
    private val start = ZonedDateTime.parse("2026-03-01T00:00:00Z")
    private val anchor = start.toLocalDate().toEpochDay()
    private val rhythm = CompanionRhythm()

    @Test fun `only a recorded event yields a finite fading recovery window`() {
        val at = 1234567L
        assertNull(PrivateEndocrine.recoveryMetric(null, at))
        assertNull(PrivateEndocrine.recoveryMetric(at, at - 1))
        assertEquals(100, PrivateEndocrine.recoveryMetric(at, at)?.level)
        assertEquals(50, PrivateEndocrine.recoveryMetric(at, at + 1_800_000)?.level)
        assertEquals(1, PrivateEndocrine.recoveryMetric(at, at + 3_599_999)?.level)
        assertNull(PrivateEndocrine.recoveryMetric(at, at + 3_600_000))
        assertNull(PrivateEndocrine.recoveryMetric(at, Long.MAX_VALUE))
    }

    private fun cycle(time: ZonedDateTime) = PrivateEndocrine.metrics(EndocrineMode.CYCLIC, anchor, time, rhythm)

    private fun daily(time: ZonedDateTime, schedule: CompanionRhythm = rhythm) =
        PrivateEndocrine.metrics(EndocrineMode.DIURNAL, anchor, time, schedule).single()

    @Test fun `off and dates before the anchor never project private signals`() {
        assertTrue(PrivateEndocrine.metrics(EndocrineMode.OFF, anchor, start, rhythm).isEmpty())
        for (mode in EndocrineMode.entries) {
            assertTrue(PrivateEndocrine.metrics(mode, anchor, start.minusNanos(1), rhythm).isEmpty())
            assertTrue(PrivateEndocrine.metrics(mode, Long.MIN_VALUE, start, rhythm).isEmpty())
        }
    }

    @Test fun `day one starts at local midnight and day 29 replays day one`() {
        val first = cycle(start)
        assertEquals(listOf("雌二醇", "孕酮", "LH", "FSH"), first.map { it.label })
        assertTrue(first.all { "第1天" in it.cause })
        assertEquals(first, cycle(start.plusDays(1).minusNanos(1)))
        assertNotEquals(first.map { it.level }, cycle(start.plusDays(1)).map { it.level })
        assertTrue(cycle(start.plusDays(27)).all { "第28天" in it.cause })
        assertEquals(first, cycle(start.plusDays(28)))
        assertEquals(first, cycle(start))
    }

    @Test fun `all four fictional curves vary within bounds and repeat independently of query order`() {
        val days = (0L..27L).map { cycle(start.plusDays(it)) }
        for (offset in days.indices.reversed()) {
            assertEquals(days[offset], cycle(start.plusDays(56L + offset)))
        }
        for (metric in days.flatten()) {
            assertTrue((metric.level ?: -1) in 0..100)
            assertTrue(metric.cause.isNotBlank())
            assertFalse(listOf("排卵", "怀孕", "受孕").any { it in metric.cause })
        }
        fun level(day: Int, label: String) = checkNotNull(days[day - 1].single { it.label == label }.level)
        assertTrue(level(12, "雌二醇") > level(21, "雌二醇"))
        assertTrue(level(21, "雌二醇") > level(1, "雌二醇"))
        assertTrue(level(21, "孕酮") > level(12, "孕酮"))
        assertTrue(level(14, "LH") > level(15, "LH"))
        assertTrue(level(3, "FSH") > level(21, "FSH"))
    }

    @Test fun `local dates rather than elapsed hours control the cycle across zones and DST`() {
        assertTrue(cycle(start.withZoneSameInstant(ZoneOffset.ofHours(-1))).isEmpty())
        val midnight = start.plusHours(16).withZoneSameInstant(ZoneId.of("Asia/Shanghai"))
        assertEquals(cycle(start.plusDays(1)), cycle(midnight))
        val ny = start.withZoneSameLocal(ZoneId.of("America/New_York"))
        assertEquals(cycle(ny), cycle(ny.plusDays(28))) // 671 hours across spring forward.
        assertEquals(cycle(start.plusDays(8)), cycle(ny.plusDays(8)))
    }

    @Test fun `diurnal follows the local wake and sleep windows including overnight shifts`() {
        val morning = daily(start.plusHours(8))
        val evening = daily(start.plusHours(23))
        assertEquals("睾酮", morning.label)
        assertTrue(checkNotNull(morning.level) > checkNotNull(evening.level))
        assertEquals(morning, daily(start.withZoneSameInstant(ZoneOffset.ofHours(8))))
        val shifted = CompanionRhythm(wakeHour = 20.5f, sleepHour = 11.5f)
        assertEquals(morning, daily(start.plusHours(20).plusMinutes(30), shifted))
        assertEquals(evening, daily(start.plusHours(11).plusMinutes(30), shifted))
        for (hour in 0L..23L) {
            val time = start.plusHours(hour)
            val metric = daily(time, shifted)
            assertTrue((metric.level ?: -1) in 0..100 && metric.cause.isNotBlank())
            assertEquals(metric, daily(time.plusDays(1), shifted))
        }
    }

    @Test fun `invalid schedules do not produce a made up level`() {
        for (wake in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 24f, rhythm.sleepHour)) {
            val invalid = rhythm.copy(wakeHour = wake)
            assertTrue(PrivateEndocrine.metrics(EndocrineMode.DIURNAL, anchor, start, invalid).isEmpty())
        }
    }
}
