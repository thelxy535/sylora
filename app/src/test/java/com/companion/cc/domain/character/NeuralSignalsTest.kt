package com.companion.cc.domain.character

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class NeuralSignalsTest {
    private val zone = ZoneOffset.UTC
    private val hour = 3_600_000L
    private val noon = Instant.parse("2026-03-01T12:00:00Z").toEpochMilli()
    private val human = BodyProfile.from(CompanionRhythm(), listOf("物种：人类"))
    private val pressure = "睡眠压力（腺苷样信号）"
    private val wakeDrive = "食欲素样觉醒驱动"

    private fun BodySnapshot.brain() = metrics.filter { it.group == "脑状态" }
    private fun BodySnapshot.level(label: String) = checkNotNull(metrics.single { it.label == label }.level)

    @Test fun `human rhythm sets pressure and alertness across midnight without assuming sleep`() {
        val body = BodyEvidence(human)
        val day = body.snapshot(noon, zone)
        val night = body.snapshot(noon, ZoneOffset.ofHours(11)) // 23:00
        val early = body.snapshot(noon + 18 * hour, zone) // 06:00 next day
        assertEquals(4, day.brain().size)
        assertEquals(setOf("清醒度", pressure, wakeDrive, "持续注意余量"), day.brain().map { it.label }.toSet())
        assertTrue(night.brain().all { (it.level ?: -1) in 0..100 && it.cause.isNotBlank() })
        assertTrue(day.level(pressure) < night.level(pressure))
        assertTrue(early.level(pressure) < night.level(pressure))
        assertTrue("分步" in early.decision && "暂停复杂任务" !in early.decision)
        assertTrue(day.level("清醒度") > night.level("清醒度"))
        assertTrue(day.level("持续注意余量") > night.level("持续注意余量"))
        assertFalse("分步" in day.decision)
        assertTrue("休息" in night.decision && "分步" in night.decision)

        val owl = BodyEvidence(BodyProfile.from(CompanionRhythm.nightOwl(), listOf("物种：人类")))
        val late = owl.snapshot(noon + 11 * hour, zone)
        assertTrue(late.level("清醒度") > night.level("清醒度"))
        assertFalse("分步" in late.decision)
    }

    @Test fun `high sleep pressure alone suggests pausing complex work until completed rest`() {
        // Long waking window keeps melatonin low and attention above the brief-reply threshold.
        val profile = BodyProfile.from(CompanionRhythm(sleepHour = 2f), listOf("物种：人类"))
        val body = BodyEvidence(profile)
        val at = noon + 10 * hour // 22:00, fourteen hours after the usual wake time
        val before = body.snapshot(at - hour / 4, zone)
        val high = body.snapshot(at, zone)
        assertEquals(79, before.level(pressure))
        assertFalse("暂停复杂任务" in before.decision)
        assertEquals(80, high.level(pressure))
        assertEquals(12, high.level("褪黑素"))
        assertTrue(high.level("持续注意余量") > 40)
        assertTrue("暂停复杂任务" in high.decision && "简短" in high.decision)
        assertTrue(high.decision in body.guidance(at, zone))
        assertFalse(high.deferInitiative)

        body.ownReply("我打算休息一会。", "休息好了", at)
        assertEquals(high, body.snapshot(at, zone))
        body.ownReply("我休息好了。", null, at)
        val rested = body.snapshot(at, zone)
        assertTrue(rested.level(pressure) < high.level(pressure))
        assertEquals(high.level("褪黑素"), rested.level("褪黑素"))
        assertTrue(rested.level("清醒度") > high.level("清醒度"))
        assertTrue(rested.level("持续注意余量") > high.level("持续注意余量"))
        assertFalse("暂停复杂任务" in body.guidance(at, zone))
        assertFalse(rested.deferInitiative)
    }

    @Test fun `low attention nudges reply style without moving the melatonin gate`() {
        val body = BodyEvidence(human)
        val at = Instant.parse("2026-03-01T22:10:00Z").toEpochMilli()
        val before = body.snapshot(at, zone)
        assertEquals(41, before.level("褪黑素"))
        assertFalse(before.deferInitiative)
        assertTrue("简短" in before.decision && "分步" in before.decision)
        assertTrue(before.decision in body.guidance(at, zone))

        val atGate = body.snapshot(at + 5 * 60_000L, zone)
        assertEquals(42, atGate.level("褪黑素"))
        assertTrue(atGate.deferInitiative)
        assertTrue("收尾" in atGate.decision)
        body.ownReply("我休息好了。", null, at)
        assertFalse("分步" in body.snapshot(at, zone).decision)
        assertTrue(body.snapshot(at + 5 * 60_000L, zone).deferInitiative)
    }

    @Test fun `only completed rest relieves pressure and its effect expires after six hours`() {
        val body = BodyEvidence(human)
        val before = body.snapshot(noon, zone)
        body.ownReply("我打算休息一会。", "休息好了", noon)
        body.ownReply("我休息好了。", null, noon + 1)
        assertEquals(before, body.snapshot(noon, zone))
        val after = body.snapshot(noon + 1, zone)
        assertTrue(after.level(pressure) < before.level(pressure))
        assertTrue(after.level("清醒度") > before.level("清醒度"))
        assertTrue(after.level("持续注意余量") > before.level("持续注意余量"))
        val end = noon + 1 + 6 * hour
        assertEquals(BodyEvidence(human).snapshot(end, zone), body.snapshot(end, zone))
    }

    @Test fun `exertion boosts immediate alertness but not sustained attention`() {
        val body = BodyEvidence(human)
        val before = body.snapshot(noon, zone)
        body.ownReply("我运动完了。", null, noon)
        val after = body.snapshot(noon, zone)
        assertTrue(after.level("清醒度") > before.level("清醒度"))
        assertTrue(after.level("持续注意余量") < before.level("持续注意余量"))
        assertEquals(before.level(pressure), after.level(pressure))
    }

    @Test fun `orexin follows the rest window and briefly boosts alertness once without clearing sleep pressure`() {
        val body = BodyEvidence(human)
        val idle = BodyEvidence(human)
        val at = noon + 11 * hour // 23:00, start of the rest window
        val baseline = idle.snapshot(at, zone)
        assertTrue(baseline.level(wakeDrive) < idle.snapshot(noon, zone).level(wakeDrive))
        body.ownReply("我运动完了。", null, at)
        val active = body.snapshot(at, zone)
        assertTrue(active.level(wakeDrive) > baseline.level(wakeDrive))
        assertEquals(18, active.level("清醒度") - baseline.level("清醒度"))
        assertEquals(baseline.level(pressure), active.level(pressure))
        assertTrue(active.deferInitiative && "暂停复杂任务" in active.decision)
        val halfway = at + 3 * hour / 2
        assertEquals(9, body.snapshot(halfway, zone).level("清醒度") - idle.snapshot(halfway, zone).level("清醒度"))
        val end = at + 3 * hour
        assertEquals(idle.snapshot(end, zone), body.snapshot(end, zone))
    }

    @Test fun `rest evidence cannot opt in other species or override a no sleep card`() {
        for (facts in listOf(emptyList(), listOf("物种：精灵。需要睡眠。"), listOf("物种：人类。无需睡眠。"))) {
            val body = BodyEvidence(BodyProfile.from(CompanionRhythm(), facts))
            body.ownReply("我睡醒了。我运动完了。", null, noon)
            val snapshot = body.snapshot(noon, ZoneOffset.ofHours(11))
            assertTrue(facts.toString(), snapshot.brain().isEmpty())
            assertFalse("分步" in snapshot.decision)
            assertFalse("暂停复杂任务" in snapshot.decision)
        }
    }
}
