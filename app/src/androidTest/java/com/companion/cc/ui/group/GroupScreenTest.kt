package com.companion.cc.ui.group

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.domain.world.Neighborhood
import com.companion.cc.domain.world.NeighborhoodRoutes
import com.companion.cc.ui.theme.AppVisualTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime

class GroupScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val first = ChatCharacter.BuiltIn("one", "小璨", null, "喜欢说笑")
    private val second = ChatCharacter.Custom("two", "白夜", null, "习惯晚睡", "冷静", "owner")
    private val chat = GroupRoom("room", "夜航", listOf("one", "two"), GroupMode.CHAT, 1)
    private val emptyChat = GroupState(owner = "owner", rooms = listOf(chat), selected = chat.id, ready = true)

    @Test fun changingGroupSpeakersDoesNotStealTheReadingPosition() {
        var state by mutableStateOf(emptyChat.copy(lines = List(40) { GroupLine("r$it", null, "我", "消息 $it", it.toLong()) }))
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                Column(Modifier.width(320.dp).height(400.dp)) {
                    GroupTimeline(state, GroupMode.CHAT, emptyList(), {}) {
                        if (state.generating) item("stream") { Text("正在回复") }
                        items(state.lines.asReversed(), key = { it.id }) { Text(it.text, Modifier.height(60.dp)) }
                    }
                    GroupComposer(state, {}, {}, {}, {})
                }
            }
        }
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("消息 39"))).performScrollToIndex(20)
        compose.onNodeWithText("消息 19").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(generating = true, speaker = "one") }
        compose.onNodeWithText("消息 19").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(speaker = "two", lines = state.lines + GroupLine("a", "one", "甲", "新回复", 41L)) }
        compose.onNodeWithText("消息 19").assertIsDisplayed()
        compose.onNodeWithText("回到最新").performClick()
        compose.onNodeWithText("正在回复").assertIsDisplayed()
        compose.onNodeWithText("新回复").assertIsDisplayed()
        compose.onNodeWithText("回到最新").assertDoesNotExist()
    }

    @Test fun streetNoticeOnlyAppearsInChatAndLeavesSpaceForMessagesAndComposer() {
        var mode by mutableStateOf(GroupMode.STORY)
        val preview = LocalDateTime.of(2026, 12, 28, 6, 0)
        var time = preview
        var reads = 0
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Column(Modifier.width(320.dp).height(340.dp)) {
                        GroupTimeline(GroupState(), mode, emptyList(), {}, now = { reads++; time }) {
                            item { Text("说点什么，让大家接话。") }
                        }
                        GroupComposer(GroupState(), {}, {}, {}, {})
                    }
                }
            }
        }
        val button = compose.onNodeWithText("街区公告")
        val map = compose.onNodeWithText("街区地图")
        button.assertDoesNotExist()
        map.assertDoesNotExist()
        compose.runOnIdle { mode = GroupMode.ROLEPLAY }
        button.assertDoesNotExist()
        map.assertDoesNotExist()
        compose.runOnIdle { mode = GroupMode.CHAT }
        map.assertDoesNotExist()
        button.assertHasClickAction().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已收起"))
        compose.runOnIdle { assertEquals(0, reads) }
        button.performClick().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已展开"))
        compose.onNodeWithText(Neighborhood.at(preview).headline).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(Neighborhood.at(preview).detail).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("拟一条邀请").performScrollTo().assertIsDisplayed()
        map.performScrollTo().assertIsDisplayed().performClick()
        val last = NeighborhoodRoutes.places.last()
        compose.onNodeWithText(last.name).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("地标：${last.landmark}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("说点什么，让大家接话。").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送群消息").assertIsDisplayed()
        button.performClick()
        map.assertDoesNotExist()
        compose.onNodeWithText(Neighborhood.at(preview).detail).assertDoesNotExist()
        val opening = Neighborhood.at(preview).nextChange
        val closed = Neighborhood.at(opening).nextChange
        compose.runOnIdle { time = closed }
        button.performClick()
        map.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已收起"))
        compose.onNodeWithText(last.name).assertDoesNotExist()
        compose.onNodeWithText(Neighborhood.at(closed).headline).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("聊聊这场活动").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { mode = GroupMode.STORY }
        button.assertDoesNotExist()
        compose.onNodeWithText(Neighborhood.at(closed).headline).assertDoesNotExist()
        compose.onNodeWithText("聊聊这场活动").assertDoesNotExist()
    }

    @Test fun streetMapShowsBothNeighborsWithoutDraftingAndResetsAcrossRooms() {
        val other = chat.copy(id = "second")
        var state by mutableStateOf(emptyChat.copy(rooms = listOf(chat, other)))
        val time = LocalDateTime.of(2026, 12, 28, 6, 0)
        compose.setContent {
            AppVisualTheme(true, "normal", VisualCustomization(fluxTheme = "dark")) {
                Column(Modifier.fillMaxSize()) {
                    GroupTimeline(state, GroupMode.CHAT, emptyList(), {}, now = { time },
                        suggest = { error("Map must not create a draft") }) {}
                }
            }
        }
        val notice = compose.onNodeWithText("街区公告")
        val map = compose.onNodeWithText("街区地图")
        val collapsed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已收起")
        val expanded = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已展开")
        val places = NeighborhoodRoutes.places
        assertEquals(5, places.size)
        notice.performClick()
        map.performScrollTo().assert(collapsed).performClick().assert(expanded)
        places.forEachIndexed { index, place ->
            val previous = if (index == 0) places.last() else places[index - 1]
            val next = places.getOrNull(index + 1) ?: places.first()
            compose.onNodeWithText(place.name).performScrollTo().assert(collapsed).performClick().assert(expanded)
            compose.onNodeWithText("地标：${previous.landmark}").assertDoesNotExist()
            compose.onNodeWithText("地标：${place.landmark}").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("顺时针到${next.name}，步行约 ${place.clockwiseMinutes} 分钟").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("逆时针到${previous.name}，步行约 ${previous.clockwiseMinutes} 分钟").performScrollTo().assertIsDisplayed()
        }
        map.performScrollTo().performClick().assert(collapsed)
        map.performScrollTo().performClick()
        val last = compose.onNodeWithText(places.last().name)
        last.performScrollTo().assert(collapsed).performClick()
        compose.runOnIdle { state = state.copy(selected = other.id) }
        notice.assert(collapsed).performClick()
        map.performScrollTo().assert(collapsed).performClick()
        last.assert(collapsed)
    }

    @Test fun noticeOnlyDraftsOnExplicitTapAndRejectsStalePhaseOrDate() {
        var state by mutableStateOf(emptyChat)
        var time = LocalDateTime.of(2026, 12, 28, 6, 0)
        val preview = Neighborhood.at(time)
        val open = Neighborhood.at(preview.nextChange)
        val closed = Neighborhood.at(open.nextChange)
        val draft: (String) -> Unit = { state = state.copy(draft = it) }
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                Column(Modifier.fillMaxSize()) {
                    GroupTimeline(state, GroupMode.CHAT, listOf(first, second), {}, now = { time },
                        suggest = state.suggestionHandler({ state }, draft)) {}
                    GroupComposer(state, draft, { error("Unexpected send") }, { error("Unexpected continue") }, {})
                }
            }
        }
        val invite = compose.onNodeWithText("拟一条邀请")
        val discuss = compose.onNodeWithText("聊聊这场活动")
        val input = compose.onNode(hasSetTextAction())
        compose.onNodeWithText("街区公告").performClick()
        compose.runOnIdle { assertEquals("", state.draft) }
        invite.performScrollTo().assertIsEnabled().performClick()
        input.assertTextContains("${preview.schedule}。等活动开始了，有人想一起去看看吗？")
        invite.assertIsNotEnabled()
        compose.onNodeWithContentDescription("发送群消息").assertIsEnabled()

        // The wall clock can jump before the next timer tick. Refresh, never substitute a new draft.
        compose.runOnIdle { draft(""); time = preview.nextChange }
        invite.performScrollTo().performClick()
        compose.onNodeWithText(open.headline).assertExists()
        compose.runOnIdle { assertEquals("", state.draft) }
        invite.performScrollTo().performClick()
        input.assertTextContains("${open.schedule}。活动正在进行，有人想现在一起去看看吗？")
        compose.runOnIdle { draft(""); time = open.nextChange }
        invite.performScrollTo().performClick()
        invite.assertDoesNotExist()
        compose.runOnIdle { assertEquals("", state.draft) }
        discuss.performScrollTo().performClick()
        input.assertTextContains("${closed.schedule}。这场活动已经结束了，看到这个主题，你们会想到什么？")
        compose.runOnIdle { draft("先别发"); time = closed.nextChange }
        discuss.assertIsNotEnabled()
        input.assertTextContains("先别发")
        compose.runOnIdle { draft("") }
        discuss.performScrollTo().performClick()
        invite.assertExists()
        compose.runOnIdle { assertEquals("", state.draft) }
        compose.runOnIdle { time = time.plusDays(1) }
        invite.performScrollTo().performClick()
        compose.onNodeWithText(Neighborhood.at(time).detail).assertExists()
        compose.runOnIdle { assertEquals("", state.draft) }
        invite.performScrollTo().performClick()
        input.performTextReplacement("有人想一起去吗？")
        compose.runOnIdle { assertEquals("有人想一起去吗？", state.draft) }
    }

    @Test fun staleSuggestionCannotReplaceAnyInputOrLeakAcrossRoomsAccountsOrModes() {
        var live = emptyChat
        val write: (String) -> Unit = { live = live.copy(draft = it) }
        val tap = requireNotNull(emptyChat.suggestionHandler({ live }, write))
        val other = chat.copy(id = "another")
        for (blocked in listOf(
            emptyChat.copy(draft = " "), emptyChat.copy(draft = "正在输入"),
            emptyChat.copy(ready = false), emptyChat.copy(editing = true),
            emptyChat.copy(saving = true), emptyChat.copy(generating = true),
            emptyChat.copy(rooms = emptyList()), emptyChat.copy(selected = null),
            emptyChat.copy(owner = "another"), emptyChat.copy(rooms = listOf(other), selected = other.id),
            emptyChat.copy(rooms = listOf(chat.copy(mode = GroupMode.STORY))),
        )) {
            live = blocked
            tap("旧公告")
            assertEquals(blocked, live)
        }
        live = emptyChat.copy(target = first.id)
        tap("第一条")
        tap("第二条")
        assertEquals(emptyChat.copy(target = first.id, draft = "第一条"), live)
    }

    @Test fun expandedStreetNoticeRefreshesAtOpeningAfterClockJumpAndOnResume() {
        val opening = Neighborhood.at(LocalDateTime.of(2026, 12, 28, 6, 0)).nextChange
        var time = opening.minusSeconds(2)
        var reads = 0
        compose.setContent {
            AppVisualTheme(true, "normal", VisualCustomization(fluxTheme = "dark")) {
                Column(Modifier.fillMaxSize()) {
                    GroupTimeline(GroupState(), GroupMode.CHAT, listOf(first, second), {}, now = { reads++; time }) {}
                }
            }
        }
        compose.onNodeWithText("街区公告").performClick()
        compose.onNodeWithText(Neighborhood.at(time).headline).assertIsDisplayed()
        compose.runOnIdle { time = opening }
        compose.mainClock.advanceTimeBy(2_100L)
        compose.onNodeWithText(Neighborhood.at(opening).headline).assertIsDisplayed()
        val closing = Neighborhood.at(opening).nextChange
        compose.runOnIdle { time = closing }
        compose.mainClock.advanceTimeBy(60_100L, ignoreFrameDuration = true)
        compose.onNodeWithText(Neighborhood.at(closing).headline).assertIsDisplayed()
        compose.onNodeWithText("聊聊这场活动").assertExists()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        val pausedReads = compose.runOnUiThread { reads }
        compose.runOnUiThread { time = Neighborhood.at(closing).nextChange }
        compose.mainClock.advanceTimeBy(60_100L, ignoreFrameDuration = true)
        compose.runOnUiThread { assertEquals(pausedReads, reads) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText(Neighborhood.at(time).headline).assertIsDisplayed()
        compose.onNodeWithText("拟一条邀请").assertExists()
        compose.onNodeWithText("聊聊这场活动").assertDoesNotExist()
    }

    @Test fun narrowEditorNeedsTwoMembersAndKeepsTheSelectedMode() {
        var saved: Triple<String, List<String>, GroupMode>? = null
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.35f)) {
                    Surface(Modifier.width(320.dp).fillMaxHeight()) {
                        GroupEditor(null, listOf(first, second), false, { name, ids, mode -> saved = Triple(name, ids, mode) },
                            { error("Unexpected delete") })
                    }
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("  夜航  ")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("故事接龙"))
        compose.onNodeWithText("故事接龙").performClick().assertIsSelected()
        list.performScrollToNode(hasText("小璨"))
        compose.onNodeWithText("小璨").performClick()
        list.performScrollToNode(hasText("开始群聊"))
        compose.onNodeWithText("开始群聊").assertIsNotEnabled()
        list.performScrollToNode(hasText("白夜"))
        compose.onNodeWithText("白夜").performClick()
        list.performScrollToNode(hasText("开始群聊"))
        compose.onNodeWithText("开始群聊").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Triple("夜航", listOf("one", "two"), GroupMode.STORY), saved) }
    }

    @Test fun autonomousChatNeedsConfirmationAndNeverSavesTheGroupDraft() {
        var room by mutableStateOf(GroupRoom("room", "夜航", listOf("one", "two"), GroupMode.CHAT, 1))
        val writes = mutableListOf<Boolean>()
        compose.setContent {
            AppVisualTheme(false, "normal", VisualCustomization.default()) {
                GroupEditor(room, listOf(first, second), false, { _, _, _ -> error("Unexpected group save") },
                    { error("Unexpected delete") }, { writes += it; room = room.copy(autonomous = it) })
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("还没保存的群名")
        val toggle = compose.onNodeWithText("角色自主交流")
        toggle.performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("开启本群的自主交流？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        toggle.assertIsOff().performClick()
        compose.onNodeWithText("开启").performClick()
        toggle.assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("开启本群的自主交流？").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertTextContains("还没保存的群名")
        compose.runOnIdle { assertEquals(listOf(true, false), writes) }
    }

    @Test fun memberActionIsBelowDialogueButUserAndStoryParenthesesStayInPlace() {
        val line = GroupLine("id", "one", "小璨", "（挥挥手）我正去食堂。\n[场景: 地点=路上]", 1)
        compose.setContent {
            AppVisualTheme(true, "normal", VisualCustomization(fluxTheme = "dark")) {
                Column(Modifier.fillMaxSize()) {
                    GroupBubble(line, first, GroupMode.CHAT, true, {}, {})
                    GroupBubble(line.copy(senderId = null, text = "好（挥挥手）"), null, GroupMode.CHAT, true, {}, {})
                    GroupBubble(line.copy(text = "小猫（挥挥手）"), first, GroupMode.STORY, true, {}, {})
                }
            }
        }
        val dialogue = compose.onNodeWithText("我正去食堂。").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText("挥挥手").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(action.top >= dialogue.bottom && action.height < dialogue.height)
        compose.onNodeWithText("[场景:", substring = true).assertDoesNotExist()
        compose.onNodeWithText("好（挥挥手）").assertIsDisplayed()
        compose.onNodeWithText("小猫（挥挥手）").assertIsDisplayed()
    }
    @Test fun darkConversationHasSeparateMemoryPrivateAndPlaybackControls() {
        var state by mutableStateOf(GroupState(lines = listOf(GroupLine("id", "one", "小璨", "周六去湖边吧！", 1))))
        var opened = false
        var marked = false
        var resumed = false
        compose.setContent {
            AppVisualTheme(true, "normal", VisualCustomization(fluxTheme = "dark")) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.width(340.dp).padding(8.dp)) {
                        GroupBubble(state.lines.first(), first, GroupMode.CHAT, true, { opened = true }, { marked = true })
                        GroupComposer(state, { state = state.copy(draft = it) }, { state = state.copy(generating = true) },
                            { resumed = true }, { state = state.copy(generating = false, draft = "") })
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("记住消息").performClick()
        compose.onNodeWithContentDescription("头像").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("那就周六")
        compose.onNodeWithContentDescription("发送群消息").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("停止回复").assertIsDisplayed().performClick()
        compose.onNodeWithText("继续").performClick()
        compose.runOnIdle { assertTrue(opened && marked && resumed) }
    }
}
