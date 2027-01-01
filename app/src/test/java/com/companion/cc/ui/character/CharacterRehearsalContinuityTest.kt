package com.companion.cc.ui.character

import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.PersonalityTraits
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rehearsal speaks with the same boundaries as saved chat: no invented topics, no repeat questions. */
class CharacterRehearsalContinuityTest {
    private val card = CustomCharacter(
        "id", "u", "小禾", null, "细心，话不多", PersonalityTraits.default(), "在旧书店打工", "你来了。", emptyList(), null, null
    )

    private class FixedClock(private val at: Instant = Instant.parse("2026-12-28T15:55:00Z")) : Clock() {
        override fun instant() = at
        override fun getZone() = ZoneId.of("Asia/Shanghai")
        override fun withZone(zone: ZoneId): Clock = fixed(at, zone)
    }

    @Test
    fun `a short greeting is answered without inventing a topic`() {
        val greeting = CharacterRehearsal(card, FixedClock()).prepare("hi", previousAsked = false).prompt
        assertTrue(greeting.contains("这只是一个问候"))
        assertTrue(greeting.contains("不要把角色设定中的示例当成当前事实"))

        val real = CharacterRehearsal(card, FixedClock()).prepare("我今天把那份稿子改了第三遍。", previousAsked = false).prompt
        assertFalse(real.contains("这只是一个问候"))
    }

    @Test
    fun `a question that was just asked is not asked again in the rehearsal`() {
        val session = CharacterRehearsal(card, FixedClock())
        val first = session.prepare("昨晚赶方案到三点。", previousAsked = false)
        session.accept(first, "那你后来睡了几个小时？")

        val second = session.prepare("五个小时吧", previousAsked = true)

        assertTrue(second.prompt.contains("刚问过"))
        assertFalse(second.prompt.contains("最多自然地问一个问题"))
    }
}
