package com.companion.cc.ui.character

import com.companion.cc.domain.model.ResponseStyle
import com.companion.cc.data.mapper.CustomCharacterMapper
import com.companion.cc.data.mapper.CustomCharacterPromptMapper
import com.companion.cc.domain.character.CharacterNuanceKeys
import com.companion.cc.domain.character.CharacterBookEngine
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.repository.CustomCharacterRepository
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.PersonalLife
import com.companion.cc.domain.character.PersonalProgress
import com.companion.cc.domain.character.effectiveSceneState
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.CustomCharacter
import java.time.*
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class CharacterTemplateTest {
    private fun card(f: TemplateFields = CharacterTemplate.LISTENER.fields) = CustomCharacter(
        "id", "u", "小禾", null, f.description, f.personality, f.backstory, f.greeting, emptyList(), null, f.rules,
        rhythm = f.rhythm)

    private class TestClock(var time: Instant = Instant.parse("2026-12-28T15:55:00Z")) : Clock() {
        override fun instant() = time
        override fun getZone() = ZoneId.of("Asia/Shanghai")
        override fun withZone(zone: ZoneId): Clock = fixed(time, zone)
    }

    @Test fun templatesInheritUntouchedValuesButKeepPersonalDetails() {
        val old = CharacterTemplate.LISTENER.fields
        val fresh = CharacterTemplate.EXPLORER.fields
        val goal = CharacterNuanceKeys.LONG_GOAL
        val edited = old.copy(personality = old.personality.copy(openness = .13f,
            customTraits = old.personality.customTraits + mapOf(goal to "做自己的小报", "私有字段" to "保留")),
            rhythm = old.rhythm.copy(wakeHour = 8.5f), rules = old.rules.copy(avoidTopics = listOf("钓鱼")))
        val result = edited.applyTemplate(fresh, old)
        assertEquals(.13f, result.personality.openness)
        assertEquals(fresh.personality.extraversion, result.personality.extraversion)
        assertEquals("做自己的小报", result.personality.customTraits[goal])
        assertEquals("保留", result.personality.customTraits["私有字段"])
        assertEquals(fresh.rhythm.copy(wakeHour = 8.5f), result.rhythm)
        assertEquals(fresh.rules.topicPreferences, result.rules.topicPreferences)
        assertEquals(listOf("钓鱼"), result.rules.avoidTopics)
    }

    @Test fun relationshipDetailsAreDistinctAndSwitchingPreservesCustomOrRemovedValues() {
        val keys = listOf(CharacterNuanceKeys.PREFERENCE, CharacterNuanceKeys.LIMITS,
            CharacterNuanceKeys.RELATIONSHIP_DISTANCE, CharacterNuanceKeys.EXPRESSION_BOUNDARIES,
            CharacterNuanceKeys.CONFLICT_STYLE, CharacterNuanceKeys.PROACTIVE_HABITS)
        for (key in keys) {
            val values = CharacterTemplate.entries.map { it.fields.personality.customTraits.getValue(key) }
            assertTrue(values.all { it.isNotBlank() })
            assertEquals(values.size, values.distinct().size)
        }
        val old = CharacterTemplate.LISTENER.fields
        val fresh = CharacterTemplate.MAKER.fields
        val edited = old.copy(personality = old.personality.copy(customTraits =
            old.personality.customTraits - CharacterNuanceKeys.LIMITS + (CharacterNuanceKeys.PREFERENCE to "只喝淡茶")))
        val applied = edited.applyTemplate(fresh, old).personality.customTraits
        assertEquals("只喝淡茶", applied[CharacterNuanceKeys.PREFERENCE])
        assertNull(applied[CharacterNuanceKeys.LIMITS])
        assertEquals(fresh.personality.customTraits[CharacterNuanceKeys.CONFLICT_STYLE], applied[CharacterNuanceKeys.CONFLICT_STYLE])
    }

    @Test fun ownChoicesAndLimitsReachBothPromptPathsWithoutChangingBlankCards() {
        for (template in CharacterTemplate.entries) {
            val c = card(template.fields)
            val prompt = CharacterRehearsal(c, TestClock()).prepare("你自己呢？", false).prompt
            val system = CustomCharacterPromptMapper.toCompanionConfig(c).prompts.system
            assertTrue(prompt.contains("愿意为此放弃什么"))
            for (key in listOf(CharacterNuanceKeys.PREFERENCE, CharacterNuanceKeys.LIMITS)) {
                val value = c.personality.customTraits.getValue(key)
                assertTrue(system.contains(value))
                assertTrue(prompt.contains(value))
            }
        }
        val blank = CharacterRehearsal(card(TemplateFields()), TestClock()).prepare("你自己呢？", false).prompt
        assertFalse(blank.contains("愿意为此放弃什么"))
        assertFalse(blank.contains("不装懂，也不刻意出错"))
    }

    @Test fun privateChatPreservesLimitsAndRecentAddressBoundaryAcrossBothBackends() = runBlocking {
        val clock = TestClock()
        val inner = mock<InnerStateRepository>()
        val cards = mock<CustomCharacterRepository>()
        val character = card(CharacterTemplate.MAKER.fields)
        whenever(cards.getCharacterByIdForUser("id", "u")).thenReturn(character)
        whenever(inner.load("u", "id")).thenReturn(InnerState(lastInteractionAt = clock.millis() - 500, avoidNicknames = true))
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), cards, CharacterBookEngine(),
            mock(), mock(), inner, mock(), mock(), clock)
        val base = CustomCharacterPromptMapper.toCompanionConfig(character).prompts.system
        for (local in listOf(true, false)) {
            val prompt = assembler.assemble(base, "u", "id", "你理解错了。", local = local)
            assertTrue("这段对话里不用昵称" in prompt)
            assertTrue("撤回自己的推断" in prompt)
            for (key in listOf(CharacterNuanceKeys.PREFERENCE, CharacterNuanceKeys.LIMITS)) {
                assertTrue(character.personality.customTraits.getValue(key) in prompt)
            }
            assertFalse("这段对话里不用昵称" in assembler.assemble(base, "u", "id", "现在可以用昵称了。", local = local))
        }
    }

    @Test fun authoredVoiceAndDialogueSurviveWithoutAnEchoInRehearsalAndPrivateChat() = runBlocking {
        val sample = "这个榫头，差一毫米我都睡不着。"
        val habit = "谈起木工才用很精确的数字"
        val c = card().let { it.copy(personality = it.personality.copy(customTraits = mapOf(
            "人格底色" to "不是慢热，只是不抢话", CharacterNuanceKeys.LANGUAGE_HABITS to habit)),
            exampleDialogues = listOf(com.companion.cc.domain.model.ExampleDialogue("为什么重做？", sample))) }
        val clock = TestClock()
        val cards = mock<CustomCharacterRepository>()
        whenever(cards.getCharacterByIdForUser("id", "u")).thenReturn(c)
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "id")).thenReturn(InnerState())
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), cards, CharacterBookEngine(),
            mock(), mock(), inner, mock(), mock(), clock)
        val base = CustomCharacterPromptMapper.toCompanionConfig(c).prompts.system
        val prompts = listOf(CharacterRehearsal(c, clock).prepare("今天吃啥？", previousAsked = false).prompt) +
            listOf(false, true).map { assembler.assemble(base, "u", "id", "今天吃啥？", local = it) }
        for (prompt in prompts) {
            for (text in listOf(sample, habit, "不是慢热，只是不抢话")) {
                assertEquals(text, 1, prompt.split(text).size - 1)
            }
            assertFalse("整体表达偏克制" in prompt)
        }
    }

    @Test fun addressBoundaryRequiresAnAcceptedTurnAndCanBeReleasedOrExpire() {
        val clock = TestClock()
        val session = CharacterRehearsal(card(), clock)
        fun turn(text: String) = session.prepare(text, false)
        val cue = "这段对话里不用昵称"
        val start = turn("以后别叫我宝贝了。")
        assertTrue(start.prompt.contains(cue))
        assertFalse(turn("嗯").prompt.contains(cue))
        session.accept(start, "好。")
        assertTrue(turn("换个话题吧").prompt.contains(cue))
        assertTrue(turn("她说可以用昵称了").prompt.contains(cue))
        val allow = turn("现在可以用昵称了。")
        assertFalse(allow.prompt.contains(cue))
        session.accept(allow, "知道啦。")
        assertFalse(turn("再聊聊").prompt.contains(cue))
        session.accept(turn("请别这么叫我"), "好。")
        clock.time = clock.time.plusSeconds(1800)
        assertFalse(turn("早").prompt.contains(cue))
        assertFalse(com.google.gson.Gson().fromJson("{}", InnerState::class.java).avoidNicknames)
    }

    @Test fun directCorrectionsAreNotThirdPartyQuotesOrRequestsForSpace() {
        val session = CharacterRehearsal(card(CharacterTemplate.EXPLORER.fields), TestClock())
        fun prompt(line: String) = session.prepare(line, false).prompt
        assertTrue(prompt("你理解错了，我想自己去。").contains("撤回自己的推断"))
        assertTrue(prompt("你记错了。").contains("用陈述收住"))
        assertFalse(prompt("你误会了，先不聊了").contains("撤回自己的推断"))
        for (text in listOf("她说‘别叫我宝宝’", "他跟我说你记错了", "别叫我去开会", "我没说你误会了")) {
            val result = prompt(text)
            assertFalse(text, result.contains("这段对话里不用昵称"))
            assertFalse(text, result.contains("撤回自己的推断"))
        }
    }

    @Test fun tagsAndGreetingsRespectDifferentSeparators() {
        assertEquals(listOf("音乐", "旅行", "电影"), parseCharacterList("音乐， 旅行、音乐\n电影,", false))
        assertEquals(listOf("早呀，醒了吗？", "晚安"), parseCharacterList("早呀，醒了吗？\n晚安\n", true))
    }

    @Test fun listeningAndSpaceOverrideCuriosity() {
        val now = LocalDateTime.of(2026, 12, 28, 16, 0)
        fun cue(text: String) = PersonalLife.guidance(card(), now, InnerState(), text, true)
        assertTrue(cue("别问了，你觉得呢？").contains("不追问"))
        assertTrue(cue("今天只想让你听我说").contains("不给方案"))
        assertTrue(cue("嗯……").contains("不要从一个字推断心情"))
        assertTrue(cue("你怎么看？").contains("取舍"))
        assertTrue(cue("最近怎么样").contains("目标不是成果"))
    }

    @Test fun aPersonKeepsTheirOwnReasonButCanChangeWhenTheSituationChanges() {
        val now = LocalDateTime.of(2026, 12, 28, 16, 0)
        val preference = CharacterNuanceKeys.PREFERENCE
        val c = card().copy(personality = card().personality.copy(customTraits = mapOf(
            preference to "更在意耐用，通常愿意放弃一点新鲜感"
        )))
        val own = PersonalLife.guidance(c, now, InnerState(), "你自己呢？", false)
        assertTrue(own.contains("愿意为此放弃什么"))
        for (query in listOf("如果情况变了，你会改主意吗？", "那你会不会改主意？", "你依然选海边吗？", "你还是会选海边吗？")) {
            val rethink = PersonalLife.guidance(c, now, InnerState(), query, true)
            assertTrue(query, rethink.contains("新情况影响了当时的理由才改口"))
            assertTrue(query, rethink.contains("用陈述收住"))
        }
        for (query in listOf("我改主意了。", "她说：‘你还是会选海边吗？’")) {
            assertFalse(query, PersonalLife.guidance(c, now, InnerState(), query, true).contains("才改口"))
        }
    }

    @Test fun ordinarySharingDoesNotMakeTheCharacterPerformItsWholeBiography() {
        val now = LocalDateTime.of(2026, 12, 28, 16, 0)
        val state = InnerState(emotionalAftertaste = "刚缓和下来")
        val prompt = PersonalLife.guidance(card(), now, state, "今天风挺大的。", true)
        assertTrue(prompt.contains("上一轮的余味"))
        assertFalse(prompt.contains("生活底色"))
        assertFalse(prompt.contains("愿意为此放弃什么"))
    }

    @Test fun anOutgoingCharacterDoesNotInterviewSomeoneWhoWantsSpaceOrAnAnswer() {
        val session = CharacterRehearsal(card(CharacterTemplate.EXPLORER.fields), TestClock())
        for (text in listOf("今晚我只想吐槽", "先不聊这件事了", "那我现在该怎么办？", "你自己呢，选哪一个？", "最近怎么样？")) {
            val prompt = session.prepare(text, false).prompt
            assertTrue(text, prompt.contains("用陈述收住"))
            assertFalse(text, prompt.contains("最多自然地问一个问题"))
        }
        assertFalse(session.prepare("比起山我更喜欢海", true).prompt.contains("刚问过"))
        session.accept(session.prepare("我在想周末去哪里。", false), "你更想去山里，还是去海边？")
        val answer = session.prepare("比起山我更喜欢海", false)
        assertTrue(answer.prompt.contains("用陈述收住"))
        assertEquals(1, answer.prompt.split("刚问过，接住回答").size - 1)
        session.accept(answer, "海边那股咸味，我也喜欢。")
        assertFalse(session.prepare("那边有一条望不到头的栈道。", false).prompt.contains("用陈述收住"))
    }

    @Test fun listeningPersistsForTheStoryButAnExplicitRequestCanChangeThePace() {
        val clock = TestClock()
        val session = CharacterRehearsal(card(), clock)
        fun turn(input: String) = session.prepare(input, false)
        val start = turn("今天只想吐槽，不用给我建议。")
        assertTrue(start.prompt.contains("不给方案"))
        assertEquals(0, turn("重试").state.listeningTurns)
        session.accept(start, "嗯，慢慢说。")
        repeat(2) {
            val more = turn("后来他把文件退回来了。")
            assertTrue(more.prompt.contains("不给方案"))
            session.accept(more, "已经是第三遍了啊。")
        }
        val help = turn("那我现在该怎么办？")
        assertTrue(help.prompt.contains("主动问办法"))
        assertFalse(help.prompt.contains("不给方案"))
        session.accept(help, "可以先把两次的批注并排看看。")
        assertEquals(0, turn("嗯").state.listeningTurns)
        assertFalse(turn("嗯").prompt.contains("不给方案"))
    }

    @Test fun listeningExpiresAndDoesNotLatchOnToNewTopicsOrReportedSpeech() {
        val clock = TestClock()
        val session = CharacterRehearsal(card(), clock)
        fun turn(input: String) = session.prepare(input, false)
        for (line in listOf("我不是不想聊", "她说‘别问了’", "他不想说", "你不听我说", "她问我怎么办")) {
            assertFalse(line, turn(line).prompt.contains("对方想停下"))
            assertFalse(line, turn(line).prompt.contains("不给方案"))
            assertFalse(line, turn(line).prompt.contains("主动问办法"))
        }
        session.accept(turn("先听我讲"), "好。")
        assertTrue(turn("先不聊这个了").prompt.contains("不追问"))
        val changed = turn("说说你，最近怎么样？")
        assertFalse(changed.prompt.contains("不给方案"))
        session.accept(changed, "刚交班。")
        assertEquals(0, turn("嗯").state.listeningTurns)
        session.accept(turn("我只想吐槽"), "嗯。")
        clock.time = clock.time.plusSeconds(1800)
        assertFalse(turn("早").prompt.contains("不给方案"))
        session.accept(turn("早"), "早。")
        assertEquals(0, turn("你好").state.listeningTurns)
    }

    @Test fun batteryIsSeededOnceAndAftertasteOnlyColorsANearbyReply() {
        val c = card().let { it.copy(rhythm = it.rhythm.copy(socialBattery = .27f)) }
        val first = PersonalLife.initial(InnerState(), c)
        assertEquals(.27f, first.socialBattery)
        val used = first.copy(completedTurns = 3, socialBattery = .1f, emotionalAftertaste = "刚缓和下来")
        assertEquals(used, PersonalLife.initial(used, c))
        val now = LocalDateTime.now(TestClock())
        assertTrue(PersonalLife.guidance(c, now, used, "嗯", true).contains("刚缓和下来"))
        assertFalse(PersonalLife.guidance(c, now, used, "嗯", false).contains("刚缓和下来"))
        assertEquals(0, com.google.gson.Gson().fromJson("{}", InnerState::class.java).listeningTurns)
    }

    @Test fun knowledgeOnlyWhenRelevantAndNeverFromAnotherDraft() {
        val original = card().copy(scenario = "旧车站的录音间", characterBook = listOf(
            CharacterBookEntry(listOf("站台"), "蓝色挂钟慢了三分钟"),
            CharacterBookEntry(emptyList(), "窗框是绿色的", constant = true),
            CharacterBookEntry(listOf("站台"), "已作废的班次", enabled = false)))
        val session = CharacterRehearsal(original, TestClock())
        val first = session.prepare("站台在哪？", false).prompt
        assertTrue(first.contains("旧车站的录音间"))
        assertTrue(first.contains("## 开场设定"))
        assertFalse(first.contains("## 当前场景"))
        assertTrue(first.contains("蓝色挂钟慢了三分钟"))
        assertFalse(first.contains("已作废的班次"))
        val second = session.prepare("早", false).prompt
        assertTrue(second.contains("窗框是绿色的"))
        assertFalse(second.contains("蓝色挂钟慢了三分钟"))
        assertFalse(CharacterRehearsal(card(), TestClock()).prepare("站台", false).prompt.contains("窗框是绿色的"))
    }

    @Test fun onlyAcceptedTurnsCarryStateAcrossMidnightAndNotOvernight() {
        val clock = TestClock()
        val rehearsal = CharacterRehearsal(card(), clock)
        val first = rehearsal.prepare("在哪儿？", false)
        // A complete non-verbal reply is valid; a truncated stage token isn't.
        assertTrue(runCatching { rehearsal.accept(first, "[动作: 拿起杯子") }.isFailure)
        assertTrue(runCatching { rehearsal.accept(first, "[场景: 房间=书房]") }.isFailure)
        assertEquals(0L, rehearsal.prepare("重试", false).state.lastInteractionAt)
        val (line, action) = rehearsal.accept(first, "我在厨房。\n[动作: 拿起杯子]")
        assertEquals("我在厨房。", line)
        assertEquals("拿起杯子", action)
        clock.time = clock.time.plusSeconds(360)
        val near = rehearsal.prepare("嗯", true)
        assertEquals("厨房", near.state.effectiveSceneState().room)
        assertEquals("杯子", near.state.effectiveSceneState().heldItem)
        assertTrue(near.prompt.contains("不再追问"))
        clock.time = clock.time.plusSeconds(12 * 3600)
        val late = rehearsal.prepare("在干嘛？", true)
        assertEquals("", late.state.effectiveSceneState().room)
        assertEquals("", late.state.recentAction)
        assertFalse(late.prompt.contains("拿起杯子"))
        assertTrue(late.prompt.contains("旧的动作、位置不代表现在"))
    }

    @Test fun aFinishedProjectDoesNotRemainInTheCharactersHandsOrRestartTomorrow() {
        val clock = TestClock()
        val base = card(CharacterTemplate.EXPLORER.fields)
        val goal = CharacterNuanceKeys.LONG_GOAL
        val single = base.copy(personality = base.personality.copy(customTraits = mapOf(goal to base.personality.customTraits.getValue(goal))))
        val session = CharacterRehearsal(single, clock)
        session.accept(session.prepare("忙吗？", false), "我正在画溪谷地图。\n[动作: 坐到书桌，拿起铅笔，画溪谷地图]")
        val working = session.prepare("画完了吗？", false)
        assertEquals("画溪谷地图", working.state.currentActivity)
        session.accept(working, "我把溪谷地图画完了。")
        val done = session.prepare("嗯……", false)
        assertEquals("done", done.state.project?.phase)
        assertTrue(done.prompt.contains("用陈述收住"))
        assertFalse(session.prepare("嗯？", false).prompt.contains("不要从一个字推断心情"))
        assertEquals("", done.state.currentActivity)
        assertEquals("", done.state.effectiveSceneState().activity)
        assertEquals("铅笔", done.state.effectiveSceneState().heldItem)
        assertEquals("书房", done.state.effectiveSceneState().room)
        assertFalse(done.prompt.contains("坐到书桌"))
        clock.time = clock.time.plusSeconds(12 * 3600)
        val tomorrow = session.prepare("进展呢？", false)
        assertTrue(tomorrow.prompt.contains("已经完成，不从头再做一次"))
        assertFalse(tomorrow.prompt.contains("更惦记「$goal」"))
        val tea = InnerState(currentActivity = "烧水", recentAction = "拿起茶壶")
        val paused = PersonalProgress.record(single, tea, "我把溪谷地图暂时搁下了。", clock.millis())
        assertEquals("烧水", paused.currentActivity)
        assertEquals("拿起茶壶", paused.recentAction)
    }

    @Test fun personalGoalNeedsItsOwnExplicitReportAndDoesNotAdvanceWithTime() {
        val clock = TestClock()
        val rehearsal = CharacterRehearsal(card(CharacterTemplate.EXPLORER.fields), clock)
        fun say(reply: String) = rehearsal.accept(rehearsal.prepare("你的溪谷地图画完了？", false), reply)
        assertNull(rehearsal.prepare("你已经完成了溪谷地图", false).state.project)
        say("我还没开始画溪谷地图。")
        assertEquals("planned", rehearsal.prepare("嗯", false).state.project?.phase)
        say("我正在画溪谷地图。")
        clock.time = clock.time.plusSeconds(3600 * 13)
        val tomorrow = rehearsal.prepare("进展呢？", false)
        assertEquals("working", tomorrow.state.project?.phase)
        assertTrue(tomorrow.prompt.contains("12月28日提过自己的目标：当时在做"))
        say("我把溪谷地图暂时搁下了。")
        assertTrue(rehearsal.prepare("嗯", false).prompt.contains("没说已重启"))
        say("我终于把溪谷地图画完了！")
        val done = rehearsal.prepare("后来呢", false)
        assertEquals("done", done.state.project?.phase)
        assertTrue(done.prompt.contains("不从头再做一次"))
        clock.time = clock.time.plusSeconds(15 * 86400)
        assertFalse(rehearsal.prepare("后来呢", false).prompt.contains("不从头再做一次"))
    }

    @Test fun bothChatPathsCarrySceneOnlyWhenRelevantAndDoNotReviveOldProjects() = runBlocking {
        val clock = TestClock()
        val character = card(CharacterTemplate.EXPLORER.fields)
        val session = CharacterRehearsal(character, clock)
        session.accept(session.prepare("地图画完了吗？", false), "我把溪谷地图画完了。")
        assertTrue(session.prepare("后来呢？", false).prompt.contains("不从头再做一次"))
        clock.time = clock.time.plusSeconds(2)
        session.accept(session.prepare("我刚喝完茶。", false), "我也刚喝完。\n[场景: 地点=北堤休息亭; 手持=黄铜杯]")
        val inner = mock<InnerStateRepository>()
        whenever(inner.load("u", "id")).thenReturn(session.prepare("接着聊。", false).state)
        val cards = mock<CustomCharacterRepository>()
        whenever(cards.getCharacterByIdForUser("id", "u")).thenReturn(character)
        val assembler = CharacterReplyAssembler(mock(), EmotionalEngine(), cards, CharacterBookEngine(),
            mock(), mock(), inner, mock(), mock(), clock)
        val base = CustomCharacterPromptMapper.toCompanionConfig(character).prompts.system
        for (query in listOf("今天的茶挺香。", "先听我说。", "先不聊这个了。", "你好！", "你记错了。", "嗯", "后来呢？", "溪谷地图画完了吗？")) {
            val prompts = listOf(session.prepare(query, false).prompt) + listOf(false, true).map {
                assembler.assemble(base, "u", "id", query, local = it)
            }
            for (prompt in prompts) {
                assertEquals(query, 1, prompt.split("【这一轮怎么接话】").size - 1)
                if (query == "今天的茶挺香。") assertEquals(query, 1, prompt.split("北堤休息亭").size - 1)
                if (query in listOf("先听我说。", "先不聊这个了。", "你好！", "你记错了。")) {
                    assertFalse(query, prompt.contains("北堤休息亭"))
                }
                assertEquals(query, query == "溪谷地图画完了吗？", prompt.contains("不从头再做一次"))
            }
        }
    }

    @Test fun checkpointsIgnoreGuessesOtherPeoplePartialsAndUnrelatedTasks() {
        val original = card(CharacterTemplate.EXPLORER.fields)
        val state = InnerState()
        for (text in listOf("我明天就把溪谷地图画完了。", "我朋友画完了溪谷地图。", "你完成了溪谷地图吗？",
            "我以为我画完了溪谷地图。", "我说‘我画完了溪谷地图’。", "我还在等溪谷地图。", "我已经画完了溪谷地图的初稿。",
            "我把溪谷地图的图例画完了。", "我正在做饭，桌上有张溪谷地图。", "我还没画完别的地图。")) {
            assertNull(text, PersonalProgress.record(original, state, text, 100).project)
        }
    }

    @Test fun goalEvidenceNeedsMoreThanAClassifierAndUnderstandsNegativeTitles() {
        fun phase(text: String, template: CharacterTemplate) =
            PersonalProgress.record(card(template.fields), InnerState(), text, 100).project?.phase
        val map = CharacterTemplate.EXPLORER
        val radio = CharacterTemplate.LISTENER
        assertNull(phase("我正在画一张明信片。", map))
        assertNull(phase("她说：“今天天气好。我画完了溪谷地图。”", map))
        assertNull(phase("我正在剪一期访谈。", radio))
        assertNull(phase("我正在剪今晚的节目。", radio))
        assertEquals("working", phase("我正在剪不配乐的节目。", radio))
        assertEquals("done", phase("我把那期不配乐的节目剪完了。", radio))
        assertNull(phase("我还没把那期不配乐的节目剪完了。", radio))
    }

    @Test fun respectCurrentRequestEvenWhenSomeoneChangesTheirMindWithinATurn() {
        val session = CharacterRehearsal(card(), TestClock())
        for (text in listOf("不用告诉我该怎么办", "我不想听任何建议", "别急着帮我分析", "听我说，现在不要给我建议")) {
            val prompt = session.prepare(text, false).prompt
            assertTrue(text, prompt.contains("不给方案"))
            assertFalse(text, prompt.contains("主动问办法"))
        }
        val help = session.prepare("刚才我只想吐槽，不过现在我该怎么办？", false)
        assertTrue(help.prompt.contains("主动问办法"))
    }

    @Test fun savedGoalIsBoundToCardAndGoalNotRawDialogue() {
        val original = card(CharacterTemplate.MAKER.fields)
        val clock = TestClock()
        val now = LocalDateTime.now(clock)
        val state = PersonalProgress.record(original, InnerState(), "我修好了老收音机。私人消息不应复制。", clock.millis())
        assertEquals("done", state.project?.phase)
        val gson = com.google.gson.Gson()
        val json = gson.toJson(state)
        assertFalse(json.contains("私人消息"))
        val restored = gson.fromJson(json, InnerState::class.java)
        fun reminder(c: CustomCharacter) = PersonalProgress.reminder(c, restored, now, clock.zone)
        assertNotNull(reminder(original))
        assertNull(reminder(original.copy(id = "someone else")))
        assertNull(reminder(original.copy(personality = card().personality)))
        assertNull(PersonalProgress.reminder(original, restored, now.minusMinutes(1), clock.zone))
        assertNull(gson.fromJson("{}", InnerState::class.java).project)
    }

    @Test fun everyTemplateSuppliesRequiredTextAndSwitchingRespectsUserEdits() {
        for (option in CharacterTemplate.entries) {
            val filled = TemplateFields().applyTemplate(option.fields)
            assertTrue(filled.description.isNotBlank() && filled.backstory.isNotBlank())
            assertNotEquals(INITIAL_GREETING, filled.greeting)
            val edited = filled.copy(description = "我的介绍", rules = filled.rules.copy(responseStyle = ResponseStyle.ROMANTIC))
            val next = CharacterTemplate.entries.first { it != option }.fields
            val result = edited.applyTemplate(next, option.fields)
            assertEquals("我的介绍", result.description)
            assertEquals(ResponseStyle.ROMANTIC, result.rules.responseStyle)
            assertEquals(next.backstory, result.backstory)
            assertEquals(next.rhythm, result.rhythm)
            assertEquals(next.greeting, result.greeting)
        }
    }

    @Test fun characterCardReaderAllowsExactlyTwoMiBAndStopsOnFirstExcessChunk() = runBlocking {
        val limit = 2 * 1024 * 1024
        val bytes = ByteArray(limit + 2 * DEFAULT_BUFFER_SIZE) { 'x'.code.toByte() }
        assertEquals(limit, readCharacterCard(ByteArrayInputStream(bytes, 0, limit)).length)
        val input = ByteArrayInputStream(bytes)
        try {
            readCharacterCard(input)
            fail("too large")
        } catch (_: IllegalArgumentException) { }
        assertTrue(input.available() > 0)
    }
}

// The real mapper relies on Android's org.json, which is only a stub on a plain JVM.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CharacterTemplatePersistenceTest {
    @Test fun authoredDetailsSurvivePersistenceAndReachTheSamePrompt() {
        val clock = Clock.fixed(Instant.parse("2026-12-28T15:55:00Z"), ZoneId.of("Asia/Shanghai"))
        fun life(c: CustomCharacter) = PersonalLife.guidance(c, LocalDateTime.now(clock), InnerState(), "最近怎么样", false, clock.zone)
        for (template in CharacterTemplate.entries) {
            val f = template.fields
            val draft = CustomCharacter("id", "u", "小禾", null, f.description, f.personality, f.backstory,
                f.greeting, emptyList(), null, f.rules, rhythm = f.rhythm,
                alternateGreetings = listOf("早呀，今天起得真早。"),
                characterBook = listOf(CharacterBookEntry(listOf("旧站"), "站台在河边", enabled = false, priority = 4, insertionOrder = 3)))
            val saved = CustomCharacterMapper.toDomain(CustomCharacterMapper.toEntity(draft))
            assertEquals(draft, saved)
            val prompts = CustomCharacterPromptMapper.toCompanionConfig(saved).prompts
            assertEquals(listOf(draft.greetingMessage) + draft.alternateGreetings, prompts.greeting)
            for (value in draft.personality.customTraits.values) assertTrue(value, prompts.system.contains(value))
            assertFalse(prompts.system.contains("站台在河边"))
            assertEquals(life(draft), life(saved))
        }
    }
}
