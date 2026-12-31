package com.companion.cc.util

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** A long-lived chat must not keep yesterday's device zone after the user travels. */
internal class DeviceWallClock(
    private val source: Clock = Clock.systemUTC(),
    private val deviceZone: () -> ZoneId = ZoneId::systemDefault,
) : Clock() {
    override fun getZone(): ZoneId = deviceZone()
    override fun instant(): Instant = source.instant()
    override fun millis(): Long = source.millis()
    override fun withZone(zone: ZoneId): Clock = source.withZone(zone)
}
