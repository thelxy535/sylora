package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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
                    Column(Modifier.verticalScroll(rememberScrollState())) { MemoryStoryMenu(story) { page = it } }
                } else {
                    MemoryStoryPage(current, character, story, false, null, { page = null }, { error("unexpected retry") },
                        { error("unexpected detail") }, { opened = it }) { Text("管理入口") }
                }
            }
        }
        for ((name, expected) in listOf("我们的故事" to "回到当天原文", "关于你" to "虚构简介", "关于我" to "暂无已确认",
            "共同约定" to "暂无已确认", "纪念日" to "最早保留的聊天", "每周回忆" to "这一周聊了",
            "高级记忆管理" to "管理入口", "时光相册" to "收藏的原句")) {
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
