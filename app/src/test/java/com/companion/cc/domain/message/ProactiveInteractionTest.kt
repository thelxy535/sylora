package com.companion.cc.domain.message

import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveInteractionTest {
    private val user = Message("1", "u", "c", MessageRole.USER, "谢谢你", 100 * HOUR_MS)
    private val answer = user.copy(id = "2", role = MessageRole.ASSISTANT, content = "很开心。", timestamp = 101 * HOUR_MS)
    private val note = answer.copy(id = "3", origin = "proactive", timestamp = 104 * HOUR_MS)
    private val turn = listOf(user, answer)
    private val eager = TemperamentProfile(clinginess = 1f)

    @Test fun `wait for a real reply even after a single proactive note`() {
        assertNull(ProactiveInteraction.from(turn + note + note.copy(origin = "system")))
        assertNull(ProactiveInteraction.from(turn + note + user.copy(timestamp = 110 * HOUR_MS)))
        assertNull(ProactiveInteraction.from(listOf(user, answer.copy(content = "还想继续吗？"))))
        assertNull(ProactiveInteraction.from(listOf(user.copy(content = "先别打扰我"), answer)))
        val interaction = requireNotNull(ProactiveInteraction.from(turn + note.copy(origin = "system")))
        assertEquals(answer.timestamp, interaction.lastChatAt)
        assertEquals(ProactiveTone.WARM, interaction.tone)
        assertFalse(interaction.withinBudget(eager, 200 * HOUR_MS, note.timestamp, 0, emptyList()))
    }

    @Test fun `calendar cap rolling cap and cooldown all survive a reply`() {
        val interaction = requireNotNull(ProactiveInteraction.from(turn))
        val now = 104 * HOUR_MS
        val previous = note.copy(timestamp = 99 * HOUR_MS)
        assertTrue(interaction.withinBudget(eager, now, previous.timestamp, 1, listOf(previous)))
        assertFalse(interaction.withinBudget(eager, now - 1, previous.timestamp, 0, emptyList()))
        assertFalse(interaction.withinBudget(eager, now, 0, 2, emptyList()))
        assertFalse(interaction.withinBudget(eager, now, 0, 0, listOf(previous, note.copy(timestamp = 88 * HOUR_MS))))
    }

    @Test fun `quiet hours and overnight sleep are independent of relationship and impulse`() {
        fun contact(hour: Double, start: Int = 0, end: Int = 0) = ProactiveEngine.decide(
            eager, EmotionalState.happy(), 30 * HOUR_MS, hour, start, end, CompanionRhythm.nightOwl()
        ).shouldReachOut
        assertTrue(contact(1.5))
        assertFalse(contact(2.0))
        assertFalse(contact(9.99))
        assertTrue(contact(10.0))
        assertFalse(contact(1.5, 22, 8))
        assertFalse(contact(12.0, 12, 14))
        assertTrue(contact(14.0, 12, 14))
    }

    @Test fun `early relationships need space and goodnight is not an invitation to wake someone`() {
        fun decide(stage: String, hours: Long, tone: ProactiveTone = ProactiveTone.NEUTRAL) = ProactiveEngine.decide(
            eager, EmotionalState.default(), hours * HOUR_MS, 14.0, innerState = InnerState(relationshipStage = stage), tone = tone
        ).shouldReachOut
        assertFalse(decide("初识", 6))
        assertTrue(decide("亲近", 6))
        assertFalse(decide("需要修复", 72))
        val tone = requireNotNull(ProactiveInteraction.from(listOf(user.copy(content = "我去睡了，晚安"), answer))).tone
        assertFalse(decide("亲近", 7, tone))
        assertTrue(decide("亲近", 8, tone))
        assertFalse(decide("亲近", 3, ProactiveTone.BUSY))
    }

    @Test fun `offline copy and generated guidance respect afternoon and relationship boundaries`() {
        val period = ProactivePeriod.at(15)
        val copy = ProactiveMessagePool.pick("custom", period, emptyList(), ProactiveTone.WARM, "初识")
        assertTrue(copy.contains("下午"))
        assertFalse(copy.contains("想你"))
        val guidance = ProactiveMessageGuidance.opening(
            period, "初识", ProactiveTone.GENTLE, ProactiveDecision(0.8f, true, "分享"), "读书"
        )
        assertTrue(guidance.contains("下午") && guidance.contains("初识") && guidance.contains("不给建议"))
        assertEquals(ProactivePeriod.NIGHT, ProactivePeriod.at(1))
    }
}
