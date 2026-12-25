package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.domain.memory.GraphQuery
import com.companion.cc.domain.memory.GraphSnapshot
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.StoryEvidence
import com.companion.cc.domain.memory.StoryMessage
import com.companion.cc.domain.memory.buildMemoryStory
import com.companion.cc.domain.model.ChatCharacter
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MemoryStoryEntryComposeTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun pendingPromptBecomesAQuietRouteToPreferencesOnNarrowScreens() {
        var pending by mutableStateOf(3)
        var opened by mutableStateOf(false)
        var favorites = false
        ui.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Column(Modifier.width(320.dp).height(420.dp).verticalScroll(rememberScrollState())) {
                        if (opened) {
                            MemoryCapturePicker(MemoryCapturePreference.ASK_FIRST) { error("unexpected change") }
                        } else {
                            MemoryStoryMenu(null, pending, { opened = true }, { favorites = true }) { error("unexpected page") }
                        }
                    }
                }
            }
        }
        ui.onNodeWithText("我们的故事").assertIsDisplayed()
        ui.onNodeWithText("3 条待确认").assertIsDisplayed()
        ui.onNodeWithText("记忆偏好与稍后确认").assertDoesNotExist()
        ui.onNodeWithText("要记住吗？").performClick()
        ui.onNodeWithText("记忆偏好").assertIsDisplayed()
        ui.runOnIdle { opened = false; pending = 0 }
        ui.onNodeWithText("要记住吗？").assertDoesNotExist()
        ui.onNodeWithText("高级记忆管理").assertDoesNotExist()
        ui.onNodeWithText("更多选项").performScrollTo().performClick()
        ui.onNodeWithText("收藏").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(true, favorites) }
        ui.onNodeWithText("更多选项").performScrollTo().performClick()
        ui.onNodeWithText("收藏").assertDoesNotExist()
        ui.onNodeWithText("记忆偏好与稍后确认").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithText("记忆偏好").performScrollTo().performClick()
        ui.onNode(isSelectable() and isSelected()).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun sourceExpandsToTheOriginalAndTheCorrectMemory() {
        val character = ChatCharacter.BuiltIn("one", "角色甲", null, "简介")
        val node = memory("tea", "我喜欢红茶")
        val story = buildMemoryStory("a", character.id, 10, ZoneOffset.UTC, listOf(node),
            listOf(StoryEvidence(node.id, "source")), emptySet(), emptyList(),
            sequenceOf(StoryMessage("source", "a", character.id, "user", 1, node.content, false, null)))
        var original: String? = null
        var detail: String? = null
        ui.setContent {
            MaterialTheme {
                MemoryStoryPage(StorySection.USER, character, story, false, null, {}, {}, { detail = it },
                    { original = it }) { error("unexpected management") }
            }
        }
        ui.onNodeWithText("回到聊天原文").assertDoesNotExist()
        ui.onNodeWithText("记忆详情与来源").performScrollTo().performClick()
        ui.onNodeWithText("回到聊天原文").performScrollTo().performClick()
        ui.onNodeWithText("查看记忆详情").performScrollTo().performClick()
        ui.runOnIdle { assertEquals("source", original); assertEquals("tea", detail) }
    }

    @Test
    fun treeOnlyOpensNodesOnTheCurrentPath() {
        val first = memory("tea", "我喜欢红茶")
        val hidden = memory("old", "旧分支内容")
        val graph = GraphSnapshot(listOf(first, hidden), emptyList(), listOf(first.id, hidden.id), emptyList(),
            false, 0, GraphQuery(first.scopeKey), 10)
        var opened: String? = null
        ui.setContent { MaterialTheme { MemoryTimelineView(graph.visibleGraph(setOf(first.id))) { opened = it } } }
        ui.onNodeWithText(hidden.title).assertDoesNotExist()
        ui.onNodeWithText(first.title).performClick()
        ui.runOnIdle { assertEquals(first.id, opened) }
    }

    private fun memory(id: String, content: String) = MemoryNodeEntity(
        id, MemoryScopeKey.forCharacter("a", "one"), "preference", "user", "user", content, content,
        validFrom = 1, createdAt = 1, updatedAt = 2
    )

    @Test
    fun sectionsStayReachableWithoutMemoriesAndAlbumReturnsToActualMessage() {
        val character = ChatCharacter.BuiltIn("one", "角色甲", null, "虚构简介")
        val story = buildMemoryStory("a", character.id, 10, ZoneOffset.UTC, emptyList(), emptyList(), emptySet(),
            emptyList(), sequenceOf(StoryMessage("favorite", "a", character.id, "user", 1, "收藏的原句", true, null)))
        var opened: String? = null
        ui.setContent {
            MaterialTheme {
                var page by remember { mutableStateOf<StorySection?>(null) }
                val current = page
                if (current == null) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { MemoryStoryMenu(story, 0, {}, {}) { page = it } }
                } else {
                    MemoryStoryPage(current, character, story, false, null, { page = null }, { error("unexpected retry") },
                        { error("unexpected detail") }, { opened = it }) { Text("管理入口") }
                }
            }
        }
        for ((name, expected) in listOf("我们的故事" to "回到当天原文", "关于你" to "虚构简介", "关于我" to "暂无已确认",
            "共同约定" to "暂无已确认", "纪念日" to "最早保留的聊天", "每周回忆" to "这一周聊了",
            "高级记忆管理" to "管理入口", "时光相册" to "收藏的原句")) {
            if (name == "高级记忆管理") ui.onNodeWithText("更多选项").performScrollTo().performClick()
            ui.onNodeWithText(name).performScrollTo().performClick()
            ui.onNodeWithText(expected, substring = true).assertExists()
            if (name == "时光相册") {
                ui.onNodeWithText("回到聊天原文").performClick()
                assertEquals("favorite", opened)
            }
            ui.onNodeWithContentDescription("返回记忆").performClick()
        }
    }
}
