package com.companion.cc.ui.group

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.ui.theme.AppVisualTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class GroupScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val first = ChatCharacter.BuiltIn("one", "小璨", null, "喜欢说笑")
    private val second = ChatCharacter.Custom("two", "白夜", null, "习惯晚睡", "冷静", "owner")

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
