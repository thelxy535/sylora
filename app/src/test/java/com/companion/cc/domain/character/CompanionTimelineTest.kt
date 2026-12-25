package com.companion.cc.domain.character

import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class CompanionTimelineTest {
    private val noon = LocalDateTime.of(2026, 12, 31, 14, 0)
    private val state = InnerState(relationshipStage = "熟悉")
    private val life = CompanionLife("熟悉", CompanionRhythm.nightOwl(), listOf("陶艺", "剪纸"))

    @Test fun `wake date survives midnight and reentry while project steps advance without polling`() {
        fun at(date: LocalDateTime) = CompanionTimeline.project("potter", life, date, state, 0L)
        val before = at(noon)
        val midnight = at(noon.plusHours(10))
        assertEquals(before.event, midnight.event)
        assertEquals(before.shortPlan, midnight.shortPlan)
        assertTrue(at(noon.plusHours(13)).resting)
        assertNotEquals(before.mood, at(noon.plusHours(13)).mood)
        val next = at(noon.plusDays(1))
        assertNotEquals(before.event, next.event)
        assertNotEquals(before.shortPlan, next.shortPlan)
        assertEquals(before.longGoal, next.longGoal)
        assertEquals(before, at(noon))
        assertTrue(before.interest in life.interests)
        assertNotEquals(before.interest, at(noon.plusWeeks(1)).interest)
        assertFalse(before.guidance(true).contains(before.activity))
        assertTrue(before.guidance(false).contains(before.activity))
    }

    @Test fun `voices and daily plots differ for the same chat and neither revives cached private text`() = runTest {
        val last = System.currentTimeMillis() - 1_000
        val messages = mock<MessageRepository>()
        val inner = mock<InnerStateRepository>()
        val books = mock<com.companion.cc.data.exchange.WorldBookRepository>()
        whenever(books.contextFor("u", "muse", "好")).thenReturn("\n【角色知识库】\n- 雪山城堡")
        whenever(books.contextFor("u", "xiaocan", "好")).thenReturn("")
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), mock(), CharacterBookEngine(), messages, mock(), inner, mock(), books)
        suspend fun prompt(id: String): String {
            whenever(inner.load("u", id)).thenReturn(state.copy(lastInteractionAt = last, scene = "在厨房",
                lifeThread = "隐藏话题", caringAbout = "隐藏话题", lastInteractionMeaning = "隐藏话题"))
            whenever(messages.getLatestMessagesOnce("u", id, 6)).thenReturn(listOf(
                Message("a", "u", id, MessageRole.ASSISTANT, "要说说吗？", last)))
            return assembler.assemble("角色", "u", id, "好", local = true)
        }
        val muse = prompt("muse")
        val xiaocan = prompt("xiaocan")
        assertTrue(muse.split("雪山城堡").size == 2 && "雪山城堡" !in xiaocan)
        assertTrue("冷笑话" in muse && "推理小说手记" in muse && "街角相册" !in muse)
        assertTrue("夸张比喻" in xiaocan && "街角相册" in xiaocan && "推理小说手记" !in xiaocan)
        for (text in listOf(muse, xiaocan)) {
            assertTrue("在厨房" in text && "不再提问" in text)
            assertFalse("隐藏话题" in text || "作息倾向" in text)
        }
    }

    @Test fun `summary drops a result when the account changes during loading`() = runTest {
        val identity = mock<CurrentUserProvider>()
        whenever(identity.requireUserId()).thenReturn("u", "other")
        val resolver = mock<CharacterPromptResolver>()
        val config = mock<com.companion.cc.domain.model.CompanionConfig>()
        val personality = mock<com.companion.cc.domain.model.PersonalityConfig>()
        whenever(config.personality).thenReturn(personality)
        whenever(resolver.resolve("muse")).thenReturn(ResolvedCharacterPrompt(config, CharacterPromptSource.BuiltIn))
        val states = mock<InnerStateRepository>()
        whenever(states.load("u", "muse")).thenReturn(state)
        val service = CompanionLifeService(identity, mock(), resolver, states)
        assertNull(service.summary("u", "muse", noon))
        assertNull(service.summary("u", "muse", noon))
        verify(states, times(1)).load("u", "muse")
    }

    @Test fun `reserved friendships take more exchanges and do not turn conflict into progress`() {
        var previous = InnerState(relationshipStage = "初识")
        fun turn(text: String, emotion: EmotionalState = EmotionalState.happy()) {
            previous = InnerStateTransition.afterInteraction(previous, TemperamentProfile.forCharacter("muse"), emotion, text)
        }
        turn("以后别再联系我")
        repeat(10) { turn("嗯") }
        turn("现在有空了")
        turn("不可以主动找我")
        assertTrue(previous.contactPaused)
        assertEquals("熟悉", previous.relationshipStage)
        repeat(8) { turn("先停一停", EmotionalState.default().copy(attitude = com.companion.cc.domain.model.Attitude.UPSET)) }
        turn("现在可以主动找我")
        assertFalse(previous.contactPaused)
        assertEquals("熟悉", previous.relationshipStage)
        repeat(4) { turn("好") }
        assertEquals("亲近", previous.relationshipStage)
    }

    @Test fun `user location and a new idea do not move the character out of the kitchen`() {
        val before = InnerState(scene = "在厨房", currentActivity = "烧水", recentAction = "看着水壶",
            physicalScene = SceneState(location = "家", room = "厨房", posture = "坐着", activity = "烧水"))
        val same = SceneContinuityPolicy.update(before, "我想到了。你在外面要小心。", null, 1)
        assertEquals(before.scene, same.scene)
        val moved = SceneContinuityPolicy.update(same, "我已经出门了。", null, 2)
        assertEquals("外面", moved.effectiveSceneState().location)
        assertEquals("", moved.effectiveSceneState().room)
        assertEquals("", moved.effectiveSceneState().posture)
        assertEquals("", moved.currentActivity)
        assertEquals("", moved.recentAction)
        assertEquals("", moved.effectiveSceneState().activity)
        assertEquals("在外面", SceneContinuityPolicy.update(moved, "我准备回家了。你回到家了吗？", null, 3).scene)
    }
}
