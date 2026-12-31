package com.companion.cc.domain.character

import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class CompanionLifeTest {
    @Test fun `muse wakes at seven and settles at ten while xiaocan wakes later`() {
        val muse = CompanionRhythmDefaults.forCharacter("muse")
        assertTrue(muse.isRestingAt(22f))
        assertFalse(muse.isRestingAt(7f))
        assertTrue(CompanionRhythmDefaults.forCharacter("xiaocan").isRestingAt(7f))
    }

    @Test fun `night owl interest stays coherent across midnight and yields to existing scenes`() {
        val life = CompanionLife("初识", CompanionRhythm.nightOwl(), listOf("拍照", "绘画"))
        val evening = LocalDateTime.of(2026, 11, 14, 23, 30)
        assertEquals(life.activity(evening), life.activity(evening.plusMinutes(45)))
        assertTrue(life.activity(evening.plusHours(1)).contains("临近休息"))
        assertNotEquals(life.activity(evening), life.activity(evening.plusDays(1)))
        assertTrue(life.activity(evening.plusHours(4)).contains("休息"))
        assertFalse(life.guidance(evening, true).contains(life.activity(evening)))
        assertTrue(life.guidance(evening, false).contains(life.activity(evening)))
    }

    @Test fun `short gaps do not recharge by reopening but a long break restores the social battery`() {
        val before = InnerState(socialBattery = 0.12f, emotionalAftertaste = "疲惫", lastInteractionAt = 100L)
        fun advance(gap: Long) = CompanionMindEngine.advance(before, EmotionalState.default(), CompanionRhythm(), 15.0, gap).state
        assertEquals(before.socialBattery, advance(0L).socialBattery, 0f)
        val nextDay = advance(86_400_000L)
        assertTrue(nextDay.socialBattery > 0.5f)
        assertEquals("", nextDay.emotionalAftertaste)
        assertEquals(before.lastInteractionAt, nextDay.lastInteractionAt)
    }

    @Test fun `a fresh group plan takes precedence over private routine on local and cloud turns`() = runTest {
        val now = System.currentTimeMillis()
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "c")).thenReturn(InnerState(lastInteractionAt = now - 3 * 3_600_000L,
            currentActivity = "整理衣柜", scene = "卧室"))
        val messages = mock<MessageRepository>()
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), mock(), CharacterBookEngine(), messages, mock(), inner, mock(), mock())
        val plan = requireNotNull(RecentActivity.fromReply("我准备去吃饭啦！口令是蓝鸟", now - 21_000))
        for (local in listOf(true, false)) {
            val prompt = assembler.assemble("角色", "u", "c", "现在干什么？", local = local, groupActivity = plan)
            assertTrue("准备吃饭" in prompt && "不到一分钟" in prompt && "不能说已经完成" in prompt)
            assertFalse(listOf("3 小时", "整理衣柜", "卧室", "蓝鸟", "这一生活日的小事").any { it in prompt })
        }
        verify(inner, never()).save(any(), any(), any())
    }

    @Test fun `current user row and proactive messages do not hide the last completed chat or advance it`() = runTest {
        val now = System.currentTimeMillis()
        val last = Message("1", "u", "c", MessageRole.ASSISTANT, "晚安", now - 3 * 3_600_000L)
        val messages = mock<MessageRepository>()
        whenever(messages.lastChatReply(eq("u"), eq("c"), any())).thenReturn(last)
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "c")).thenReturn(InnerState(relationshipStage = "亲近", recentAction = "捧着热茶"))
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), mock(), CharacterBookEngine(), messages, mock(), inner, mock(), mock())
        val prompt = assembler.assemble("角色", "u", "c", includeTemperament = false)
        assertTrue(prompt.contains("3 小时"))
        assertTrue(prompt.contains("亲近"))
        assertFalse(prompt.contains("仍是同一段聊天"))
        assertFalse(prompt.contains("捧着热茶"))
        whenever(inner.load("u", "c")).thenReturn(InnerState(lastInteractionAt = now - 1000L, recentAction = "捧着热茶"))
        val current = assembler.assemble("角色", "u", "c", local = true)
        assertTrue(current.contains("捧着热茶"))
        assertFalse(current.contains("3 小时"))
        whenever(inner.load("u", "c")).thenReturn(InnerState(lastInteractionAt = now + 3_600_000L,
            recentAction = "捧着热茶", scene = "未来房间"))
        val rollback = assembler.assemble("角色", "u", "c", local = true)
        assertTrue("3 小时" in rollback)
        assertFalse("未来房间" in rollback || "捧着热茶" in rollback)
        verify(inner, never()).save(any(), any(), any())
    }
}
