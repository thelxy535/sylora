package com.companion.cc.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ConversationMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unreadFilterHidesReadHeroAndHistorySelectionKeepsTheMessageIdentity() {
        val muse = ChatCharacter.BuiltIn("muse", "缪斯", null, "")
        val unread = ChatCharacter.BuiltIn("xiaocan", "小璨", null, "")
        val message = Message("mid", "u", "muse", MessageRole.USER, "旧记录中的站台", 1L)
        val recent = HomeCharacterItem(muse, message.copy(content = "新的话题"), true)
        val rows = listOf(recent, HomeCharacterItem(unread, null, false, hasUnreadMessage = true))
        var query by mutableStateOf<String?>(null)
        var selected: Pair<String, String>? = null
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    HomeConversations(rows, emptyMap(), true, query, {}, recent, null,
                        listOf(MessageMatch(muse, message)), false, { c, id -> selected = c.id to id }, {}, {}, {}) {}
                }
            }
        }
        compose.onNodeWithText("只看未读 · 1").performScrollTo().performClick()
        compose.onNodeWithText("查看全部会话").assertIsDisplayed()
        compose.onNodeWithText("小璨").assertIsDisplayed()
        compose.onNodeWithText("缪斯").assertDoesNotExist()
        compose.runOnIdle { query = "站台" }
        compose.onNodeWithText(message.content).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("muse" to "mid", selected) }
    }
    @Test fun modelEntryIsVisibleWithNoChatsAndInEitherModeButNotDuringSearch() {
        var local by mutableStateOf(false)
        var query by mutableStateOf<String?>(null)
        var opened = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    HomeConversations(emptyList(), emptyMap(), local, query, { error("Unexpected new chat") },
                        null, null, null, false, { _, _ -> }, {}, {}, { opened++ }) { error("Unexpected chat") }
                }
            }
        }
        val link = compose.onNodeWithText("本地模型推荐与下载")
        link.assertIsDisplayed().performClick()
        compose.runOnIdle { local = true }
        link.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, opened); query = "查找" }
        link.assertDoesNotExist()
    }

    @Test fun menuDoesNotReadMessageOrOpenChat() {
        val character = ChatCharacter.BuiltIn("muse", "缪斯", null, "")
        val message = Message("id", "u", "muse", MessageRole.ASSISTANT, "还没有打开的内容", 1L)
        var row by mutableStateOf(HomeCharacterItem(character, message, true, hasUnreadMessage = true))
        var opened = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatListItem(row, { opened++ }, null,
                        onPin = { row = row.copy(pinned = !row.pinned) },
                        onMute = { row = row.copy(muted = !row.muted) })
                }
            }
        }
        fun openMenu() = compose.onNodeWithContentDescription("缪斯的会话选项").assertIsDisplayed().performClick()
        openMenu()
        compose.onNodeWithText("开启免打扰").performClick()
        openMenu()
        compose.onNodeWithText("关闭免打扰").assertIsDisplayed()
        compose.onNodeWithText("置顶会话").performClick()
        compose.onNodeWithContentDescription("已置顶").assertIsDisplayed()
        compose.onNodeWithText(message.content, substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, opened) }
        compose.onNodeWithText("缪斯").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun storyWorldOpensDirectlyFromHomeAndIsHiddenDuringSearch() {
        var query by mutableStateOf<String?>(null)
        var storyOpens = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    HomeConversations(emptyList(), emptyMap(), false, query, {}, null, null, null, false,
                        { _, _ -> }, {}, {}, {}, onStoryWorld = { storyOpens++ }) { error("Unexpected chat") }
                }
            }
        }
        val entry = compose.onNodeWithText("故事世界")
        entry.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, storyOpens); query = "查找" }
        entry.assertDoesNotExist()
    }

    @Test fun latestConversationLivesInHeroAndKeepsItsOwnMenu() {
        val muse = ChatCharacter.BuiltIn("muse", "缪斯", null, "")
        val other = ChatCharacter.BuiltIn("xiaocan", "小璨", null, "")
        val message = Message("id", "u", "muse", MessageRole.USER, "今晚去看星吗", 10L)
        val recent = HomeCharacterItem(muse, message, true)
        val rows = listOf(recent, HomeCharacterItem(other, null, false))
        var pinned = false
        var muted = false
        var opened = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    HomeConversations(rows, emptyMap(), true, null, {}, recent, null, null, false,
                        { _, _ -> }, { pinned = true }, { muted = true }, {}) { opened++ }
                }
            }
        }
        // The hero owns the latest character; the recent list only carries the other conversation.
        compose.onAllNodesWithText("缪斯").assertCountEquals(1)
        compose.onNodeWithText("小璨").assertIsDisplayed()
        compose.onNodeWithText("今晚去看星吗", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("缪斯的会话选项").performClick()
        compose.onNodeWithText("置顶会话").performClick()
        compose.runOnIdle { assertEquals(true, pinned); assertEquals(0, opened) }
        compose.onNodeWithText("缪斯").performTouchInput { longClick() }
        compose.onNodeWithText("开启免打扰").performClick()
        compose.runOnIdle { assertEquals(true, muted); assertEquals(0, opened) }
    }

    @Test fun longPressOnRowOpensConversationMenuWithoutOpeningChat() {
        val character = ChatCharacter.BuiltIn("muse", "缪斯", null, "")
        val message = Message("id", "u", "muse", MessageRole.ASSISTANT, "还没有打开的内容", 1L)
        var row by mutableStateOf(HomeCharacterItem(character, message, true, pinned = true))
        var opened = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatListItem(row, { opened++ }, null,
                        onPin = { row = row.copy(pinned = !row.pinned) },
                        onMute = { row = row.copy(muted = !row.muted) })
                }
            }
        }
        compose.onNodeWithText("缪斯").performTouchInput { longClick() }
        compose.onNodeWithText("开启免打扰").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(0, opened); assertEquals(true, row.muted) }
        compose.onNodeWithContentDescription("缪斯的会话选项").performClick()
        compose.onNodeWithText("取消置顶").performClick()
        compose.runOnIdle { assertEquals(0, opened); assertEquals(false, row.pinned) }
    }
}
