package com.companion.cc.domain.world

import com.companion.cc.util.DeviceWallClock
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NeighborhoodZoneTest {
    @Test fun openConversationAndNewBulletinAgreeAfterDeviceZoneChanges() {
        val instant = Instant.parse("2028-03-01T17:30:00Z")
        var zone: ZoneId = ZoneOffset.UTC
        val clock = DeviceWallClock(Clock.fixed(instant, ZoneOffset.UTC)) { zone }
        val before = Neighborhood.at(LocalDateTime.now(clock))
        val pinned = clock.withZone(zone)
        zone = ZoneId.of("Asia/Shanghai")
        val after = Neighborhood.at(LocalDateTime.now(clock))
        assertEquals(Neighborhood.at(LocalDateTime.ofInstant(instant, zone)), after)
        assertNotEquals(before.schedule, after.schedule)
        assertEquals(before, Neighborhood.at(LocalDateTime.now(pinned)))
        assertEquals(instant.toEpochMilli(), clock.millis())
    }
}
