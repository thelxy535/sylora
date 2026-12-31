package com.companion.cc.domain.character

import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.world.Neighborhood
import com.companion.cc.domain.world.NeighborhoodAlmanac
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class CompanionTimelineTest {
    private val noon = LocalDateTime.of(2026, 12, 31, 14, 0)
    private val state = InnerState(relationshipStage = "熟悉")
    private val life = CompanionLife("熟悉", CompanionRhythm.nightOwl(), listOf("陶艺", "剪纸"))

    @Test fun `an unfinished idea stays put through waking a break and a restart`() {
        val music = life.copy(interests = listOf("听歌"))
        fun at(date: LocalDateTime) = CompanionTimeline.project("dj", music, date, null, Long.MAX_VALUE)
        val days = (0L..16L).map { at(noon.plusDays(it)) }
        val index = (1 until days.lastIndex).first { days[it].event.startsWith("今天想空一空") }
        val before = days[index - 1]
        val pause = days[index]
        assertTrue("歌单" in pause.longGoal && before.event in pause.event)
        assertEquals(before.shortPlan, pause.shortPlan)
        val next = noon.plusDays(index + 1L)
        val asleep = at(next.withHour(5))
        assertTrue(asleep.resting)
        assertEquals(pause.event, asleep.event)
        val waking = at(next.withHour(10))
        assertTrue("还没动手" in waking.event)
        assertEquals(before.shortPlan, waking.shortPlan)
        val later = at(next)
        assertTrue("歇了一天" in later.personalPace && before.shortPlan in later.personalPace)
        assertNotEquals(before.shortPlan, later.shortPlan)
        assertEquals(days[index + 1], CompanionTimeline.project("dj", music.copy(), next, state, 0))
    }

    @Test fun `slower recovery adds rest without skipping any of the seven project steps`() {
        val plans = listOf("试试拍它的影子", "试试换个角度", "调两版颜色比一比", "把原图和影子那张拼在一起",
            "给这两张配一句话", "排进街角相册", "挑个新的街角小主角")
        for ((speed, breaks) in listOf(0.3f to 2, 0.5f to 1)) {
            val photographer = life.copy(rhythm = life.rhythm.copy(recoverySpeed = speed), interests = listOf("摄影"))
            val days = (0L..36L).map { CompanionTimeline.project("lens", photographer, noon.plusDays(it), null, Long.MAX_VALUE) }
            assertTrue(days.all { it.interest == "摄影" && "相册" in it.longGoal })
            // The first pause moves between projects. An arbitrary nine-day window can straddle two.
            val starts = days.indices.filter { days[it].event.startsWith("今天想拍的主角是") }
            assertTrue(starts.size >= 4)
            for ((start, end) in starts.zipWithNext()) {
                val cycle = days.subList(start, end)
                val pauses = cycle.indices.filter { cycle[it].event.startsWith("今天想空一空") }
                assertEquals(breaks, pauses.size)
                assertEquals(plans, cycle.filterIndexed { i, _ -> i !in pauses }.map { it.shortPlan })
                for (i in pauses) {
                    assertEquals(cycle[i - 1].shortPlan, cycle[i].shortPlan)
                    assertTrue(cycle[i].shortPlan in cycle[i + 1].personalPace)
                }
            }
        }
    }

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
            whenever(messages.lastChatReply(eq("u"), eq(id), any())).thenReturn(
                Message("a", "u", id, MessageRole.ASSISTANT, "要说说吗？", last))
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

    @Test fun `evening preview answers tomorrow once and still distinguishes yesterday`() {
        val now = noon.withHour(21)
        val summary = CompanionTimeline.project("muse", life, now, null, Long.MAX_VALUE)
        val board = Neighborhood.at(now)
        val tomorrow = "明天街区有什么活动？"
        assertTrue(board.schedule in requireNotNull(NeighborhoodAlmanac.lookup(now, tomorrow)))
        assertEquals(NeighborhoodAlmanac.lookup(now, tomorrow), summary.neighborhoodGuidance(now, tomorrow))
        val yesterday = "昨天街区有什么活动？"
        val earlier = requireNotNull(NeighborhoodAlmanac.lookup(now, yesterday))
        val answer = summary.neighborhoodGuidance(now, yesterday)
        assertEquals(earlier, answer)
        assertFalse(board.schedule in answer)
        assertTrue(answer.length <= 300)
    }

    @Test fun `a specific walking question uses the map rather than a possibly unrelated show`() {
        val summary = CompanionTimeline.project("muse", life, noon, null, Long.MAX_VALUE)
        val answer = summary.neighborhoodGuidance(noon, "从桥西阅览室到河岸长廊走路要多久？")
        assertTrue("桥西阅览室 → 河岸长廊" in answer && "约 3 分钟" in answer)
        assertFalse(Neighborhood.at(noon).schedule in answer)
    }

    @Test fun `private prompts use the local calendar not the wake day and preserve active scenes`() = runTest {
        val now = LocalDateTime.of(2027, 1, 1, 0, 30)
        val zone = ZoneId.of("Asia/Shanghai")
        val clock = Clock.fixed(now.atZone(zone).toInstant(), zone)
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "muse")).thenReturn(state.copy(lastInteractionAt = clock.millis() - 500, scene = "在厨房"))
        val cards = mock<CustomCharacterRepository>()
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), cards, CharacterBookEngine(),
            mock(), mock(), inner, mock(), mock(), clock)
        val current = Neighborhood.at(now).prompt("推理小说", true)
        val query = "明天街区有什么活动？"
        val tomorrow = requireNotNull(NeighborhoodAlmanac.lookup(now, query))
        for (local in listOf(true, false)) {
            val ordinary = assembler.assemble("角色", "u", "muse", "好", local = local)
            assertTrue("在厨房" in ordinary && current.isNotBlank() && ordinary.split(current).size == 2)
            assertFalse(tomorrow in ordinary)
            val personal = assembler.assemble("角色", "u", "muse", "你昨天去了桥西阅览室吗？", local = local)
            assertTrue("私聊中的到访问题" in personal && "在厨房" in personal)
            assertFalse(current in personal || Neighborhood.at(now).schedule in personal)
            val answer = assembler.assemble("角色", "u", "muse", query, local = local)
            assertEquals(2, answer.split(tomorrow).size)
            assertFalse(current in answer)
        }
        fun assertNoNotice(text: String) = assertFalse(Neighborhood.at(now).place in text || tomorrow in text)
        val plan = requireNotNull(RecentActivity.fromReply("我准备去吃饭啦！", clock.millis() - 21_000))
        val busy = assembler.assemble("角色", "u", "muse", query, groupActivity = plan)
        assertTrue(tomorrow in busy && plan.guidance(clock.millis()) in busy && current !in busy)
        assertNoNotice(assembler.assemble("角色", "u", "muse", "继续吃饭吧", groupActivity = plan))
        for (activity in listOf(null, plan)) {
            val check = assembler.assemble("角色", "u", "muse", "我们在桥西阅览室见面的约定还算数吗？", groupActivity = activity)
            assertTrue("私聊中的约定核对" in check && "没有明确的新日期" in check)
            assertFalse("私聊中的到访问题" in check || Neighborhood.at(now).schedule in check)
            if (activity != null) assertTrue(activity.guidance(clock.millis()) in check)
        }
        val pastVisit = assembler.assemble("角色", "u", "muse", "你昨天去了桥西阅览室吗？", groupActivity = plan)
        assertTrue("私聊中的到访问题" in pastVisit && plan.guidance(clock.millis()) in pastVisit)
        assertNoNotice(assembler.assemble("角色", "u", "muse", query, includeTemperament = false))
        // Even a colliding identifier cannot opt a custom world into the shared setting.
        val card = CustomCharacter("muse", "u", "阿月", null, "", PersonalityTraits.default(), "", "",
            emptyList(), null, null, scenario = "只生活在月球基地")
        whenever(cards.getCharacterByIdForUser("muse", "u")).thenReturn(card).thenThrow(IllegalStateException())
        assertNoNotice(assembler.assemble(card.scenario, "u", "muse", query))
        assertNoNotice(assembler.assemble("角色", "u", "muse", query))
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
