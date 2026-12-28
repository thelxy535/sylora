package com.companion.cc.domain.character

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class BodySignalsTest {
    private val noon = Instant.parse("2026-03-01T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private val zone = ZoneOffset.UTC
    private val rhythm = CompanionRhythm(wakeHour = 8f, sleepHour = 23f, recoverySpeed = 0.5f)
    private val human = BodyProfile.from(rhythm, listOf("物种：人类"))

    private fun BodySnapshot.metric(label: String) = metrics.single { it.label == label }
    private fun BodySnapshot.level(label: String) = checkNotNull(metric(label).level) { label }

    @Test fun `human hormone indices follow local waking and resting hours`() {
        val body = BodyEvidence(human)
        val morning = body.snapshot(noon, ZoneOffset.ofHours(-3)) // 09:00
        val day = body.snapshot(noon, zone)
        val night = body.snapshot(noon, ZoneOffset.ofHours(11)) // 23:00
        assertEquals(
            setOf("皮质醇", "褪黑素", "肾上腺素", "胰岛素", "胃饥饿素", "抗利尿激素"),
            day.metrics.filter { it.group == "激素活动" }.map { it.label }.toSet()
        )
        assertTrue(day.metrics.all { (it.level ?: -1) in 0..100 && it.cause.isNotBlank() })
        assertTrue(morning.level("皮质醇") > day.level("皮质醇"))
        assertTrue(night.level("褪黑素") > day.level("褪黑素"))
        assertFalse(day.deferInitiative)
        assertTrue(night.deferInitiative)
        assertTrue("休息" in night.decision)
    }

    @Test fun `melatonin at 42 defers initiative even before the rest window`() {
        val body = BodyEvidence(human)
        val before = body.snapshot(Instant.parse("2026-03-01T22:10:00Z").toEpochMilli(), zone)
        val sleepy = body.snapshot(Instant.parse("2026-03-01T22:15:00Z").toEpochMilli(), zone)
        assertEquals(41, before.level("褪黑素"))
        assertFalse(before.deferInitiative)
        assertEquals(42, sleepy.level("褪黑素"))
        assertTrue(sleepy.level("疲劳感") < 72 && sleepy.level("口渴感") < 72)
        assertTrue(sleepy.deferInitiative)
        assertTrue("收尾" in sleepy.decision)
    }

    @Test fun `a completed meal changes digestion and satiety for different intervals`() {
        val body = BodyEvidence(human)
        val baseline = body.snapshot(noon, zone)
        body.ownReply("我吃完了午饭。", null, noon)
        val fed = body.snapshot(noon, zone)
        assertTrue(fed.level("饥饿感") < baseline.level("饥饿感"))
        assertTrue(fed.level("胃饥饿素") < baseline.level("胃饥饿素"))
        assertTrue(fed.level("胰岛素") > baseline.level("胰岛素"))
        assertTrue(fed.level("消化液分泌活动") > baseline.level("消化液分泌活动"))
        assertEquals(baseline.metric("口渴感"), fed.metric("口渴感"))
        val later = body.snapshot(noon + 2 * hour, zone)
        assertEquals(baseline.level("消化液分泌活动"), later.level("消化液分泌活动"))
        assertTrue(later.level("胰岛素") > baseline.level("胰岛素"))
        val end = noon + 5 * hour
        assertEquals(BodyEvidence(human).snapshot(end, zone), body.snapshot(end, zone))
    }

    @Test fun `exercise defers initiative until drinking actually happens`() {
        val body = BodyEvidence(human)
        val before = body.snapshot(noon, zone)
        body.ownReply("我跑了三公里。", null, noon)
        val active = body.snapshot(noon, zone)
        for (label in listOf("口渴感", "疲劳感", "排汗活动", "肾上腺素", "皮质醇", "抗利尿激素")) {
            assertTrue(label, active.level(label) > before.level(label))
        }
        assertEquals(100, active.level("口渴感"))
        assertTrue(active.deferInitiative)
        assertTrue("补水" in active.decision)
        body.ownReply("我打算喝水。", "喝了口水", noon)
        assertEquals(active, body.snapshot(noon, zone))
        body.ownReply("", "喝了口水", noon)
        val hydrated = body.snapshot(noon, zone)
        assertTrue(hydrated.level("口渴感") < active.level("口渴感"))
        assertTrue(hydrated.level("抗利尿激素") < active.level("抗利尿激素"))
        assertEquals(active.metric("排汗活动"), hydrated.metric("排汗活动"))
        assertTrue(hydrated.level("肾上腺素") >= 58)
        assertTrue("兴奋" in hydrated.decision)
        assertFalse(hydrated.deferInitiative)
    }

    @Test fun `sweating fades before the exercise pulse ends`() {
        val body = BodyEvidence(human)
        body.ownReply("我运动完了。", null, noon)
        val control = BodyEvidence(human)
        val halfway = noon + 3 * hour / 2
        val later = body.snapshot(halfway, zone)
        val idle = control.snapshot(halfway, zone)
        assertEquals(idle.level("排汗活动"), later.level("排汗活动"))
        assertTrue(later.level("肾上腺素") > idle.level("肾上腺素"))
        assertTrue(later.level("肾上腺素") < body.snapshot(noon, zone).level("肾上腺素"))
        val end = noon + 3 * hour
        assertEquals(control.snapshot(end, zone), body.snapshot(end, zone))
    }

    @Test fun `plans quotes questions and future events do not change the current snapshot`() {
        val body = BodyEvidence(human)
        val before = body.snapshot(noon, zone)
        for (line in listOf("我计划跑了三公里再吃饭。", "她运动完了。", "我跑了三公里吗？", "“我吃饱了。”", "我还没喝水。")) {
            body.groupLine(line, noon)
            assertEquals(line, before, body.snapshot(noon, zone))
        }
        body.ownReply("我运动完了。我吃饱了。我喝了水。我休息好了。", null, noon + 1)
        assertEquals(before, body.snapshot(noon, zone))
        val after = body.snapshot(noon + 1, zone)
        assertTrue(after.level("肾上腺素") > before.level("肾上腺素"))
        assertTrue(after.level("疲劳感") < before.level("疲劳感"))
    }

    @Test fun `nonhuman needs stay unknown until completed and saturate at their own interval`() {
        val profile = BodyProfile.from(rhythm, listOf(
            "物种：机械精灵。无需进食。无需饮水。无需睡眠。", "生理需求：晶膜 | 6 | 润洗完了晶膜"
        ))
        val body = BodyEvidence(profile)
        body.ownReply("我吃饱了。我喝了水。我睡醒了。我运动完了。我准备润洗晶膜。", null, noon)
        val unknown = body.snapshot(noon, zone)
        assertEquals(listOf("晶膜补充需求"), unknown.metrics.map { it.label })
        assertNull(unknown.metric("晶膜补充需求").level)
        assertFalse(unknown.deferInitiative)
        body.ownReply("我润洗完了晶膜。", null, noon)
        body.ownReply("我润洗完了晶膜。", null, noon - hour) // Older replay must not move the clock back.
        val end = noon + 6 * hour
        assertEquals(0, body.snapshot(noon, zone).level("晶膜补充需求"))
        assertEquals(50, body.snapshot(noon + 3 * hour, zone).level("晶膜补充需求"))
        // The displayed index rounds to 100 before the actual deadline.
        val almost = body.snapshot(end - 1, zone)
        assertEquals(100, almost.level("晶膜补充需求"))
        assertFalse(almost.deferInitiative)
        val due = body.snapshot(end, zone)
        assertTrue(due.deferInitiative)
        assertTrue("晶膜" in due.decision)
        assertEquals(100, body.snapshot(end + hour, zone).level("晶膜补充需求"))
        body.ownReply("我润洗完了晶膜。", null, end + hour)
        assertFalse(body.snapshot(end + hour, zone).deferInitiative)
    }

    @Test fun `undeclared drinking evidence expires exactly at three hours without inferring humanity`() {
        val body = BodyEvidence(BodyProfile.from(rhythm, emptyList()))
        assertTrue(body.snapshot(noon, zone).metrics.isEmpty())
        body.ownReply("我喝了水。", null, noon)
        val end = noon + 3 * hour
        assertEquals(listOf("口渴感"), body.snapshot(end - 1, zone).metrics.map { it.label })
        assertTrue(body.snapshot(end, zone).metrics.isEmpty())
    }
}
