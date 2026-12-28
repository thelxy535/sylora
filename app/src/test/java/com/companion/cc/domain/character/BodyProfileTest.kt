package com.companion.cc.domain.character

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class BodyProfileTest {
    private val now = Instant.parse("2026-03-01T23:55:00Z").toEpochMilli()
    private val zone = ZoneOffset.UTC
    private fun readings(vararg facts: String, rhythm: CompanionRhythm = CompanionRhythm()) =
        BodyEvidence(BodyProfile.from(rhythm, facts.toList()))

    @Test fun `completion changes only its own need and fades across midnight`() {
        val body = readings("物种：人类", "体质：怕冷")
        val before = body.guidance(now, zone)
        assertTrue("体质：怕冷" in before && "更想歇一歇" in before)
        for (line in listOf("一起吃饭吧！", "我打算吃完饭，喝了水再走。", "我喝了水吗？", "如果我吃完了。", "我还没休息好。",
                "她端起杯子，喝了口水。", "我问朋友，吃饱了。", "我拿到饭了。", "我昨天吃饱了。", "她说：“[动作：喝了口水]”。", "吃好饭。")) {
            body.groupLine(line, now)
            assertEquals(line, before, body.guidance(now, zone))
        }
        body.groupLine("我吃完饭了。", now)
        assertTrue("还有饱意" in body.guidance(now, zone))
        assertFalse("不太渴" in body.guidance(now, zone))
        body.groupLine("我跑了三公里。", now + 1)
        assertTrue("活动过后想歇一歇" in body.guidance(now + 2, zone))
        body.groupLine("[动作：喝了口水]", now + 3)
        body.ownReply("我休息了一会儿。", null, now + 4)
        val later = body.guidance(now + 600_000, zone)
        assertTrue("不太渴" in later && "歇过后轻松一些" in later && "还有饱意" in later)
        assertFalse("还有饱意" in body.guidance(now + 7_200_000, zone))
        assertEquals(before, body.guidance(now + 86_400_000, zone))
        assertFalse("更想歇一歇" in readings("普通人类", rhythm = CompanionRhythm(wakeHour = 15f, sleepHour = 5f)).guidance(now, zone))
    }

    @Test fun `nonhuman exclusions custom completion interval and unknown lore`() {
        val body = readings("物种：机械精灵。无需进食。无需饮水。无需睡眠。依靠充能。", "生理设定：外壳在雾中显纹。",
            "生理需求：晶膜 | 6 | 润洗完了晶膜", "每8小时需要吸收一次月光")
        body.ownReply("我吃饱了。我喝了水。我睡醒了。我准备充满电。", null, now)
        val before = body.guidance(now, zone)
        assertFalse("饥饱：" in before || "口渴：" in before || "疲劳与休息：" in before || "能量刚补过" in before)
        assertTrue("外壳在雾中显纹" in before)
        body.ownReply("我充满电了。我润洗完了晶膜。我吸收月光了。", null, now)
        val current = body.guidance(now, zone)
        assertTrue(current, "能量刚补过" in current && "晶膜：近期已完成一次" in current && "吸收月光：近期已完成一次" in current)
        assertFalse("晶膜：近期已完成一次" in body.guidance(now + 8_000_000, zone))
        val restricted = readings("普通人类。不吃不喝。", "每8小时需要服药", "生理需求：用药 | 4 | 吃过药了")
        restricted.ownReply("我吃饱了。我喝了水。我服药了。我吃过药了。", null, now)
        val dynamic = restricted.guidance(now, zone).substringAfter("此刻倾向：")
        assertFalse("饥饱：" in dynamic || "口渴：" in dynamic || "用药：" in dynamic || "服药：" in dynamic)
        val unknown = readings("从遥远的地方来。")
        assertFalse("此刻倾向" in unknown.guidance(now, zone))
        unknown.ownReply("我喝了水。", null, now)
        assertTrue("口渴：不太渴" in unknown.guidance(now, zone))
        assertFalse("饥饱：" in unknown.guidance(now, zone))
    }
}
