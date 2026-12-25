package com.companion.cc.ui.character

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import com.companion.cc.data.character.CharacterExportFormat
import com.companion.cc.domain.model.ChatCharacter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CharacterListScreenComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun characterRow_editAndDeleteAreIndependentFromChat() {
        var chats = 0
        var edits = 0
        var deletes = 0
        composeRule.setContent {
            MaterialTheme {
                CharacterRow(
                    character = ChatCharacter.Custom(
                        id = "custom-1",
                        name = "Moss",
                        avatar = null,
                        description = "quiet",
                        personality = "calm",
                        userId = "user-1"
                    ),
                    onStartChat = { chats++ },
                    onEdit = { edits++ },
                    onDelete = { deletes++ }
                )
            }
        }

        composeRule.onNodeWithContentDescription("角色操作：Moss").performClick()
        composeRule.onNodeWithText("编辑角色").performClick()
        composeRule.onNodeWithContentDescription("角色操作：Moss").performClick()
        composeRule.onNodeWithText("取消").performClick()

        assertEquals(0, chats)
        assertEquals(1, edits)
        assertEquals(0, deletes)
    }

    @Test
    fun characterRow_longPressAndDelete_opensFarewellOnce() {
        var deletes = 0
        composeRule.setContent {
            MaterialTheme {
                CharacterRow(
                    character = ChatCharacter.Custom(
                        id = "custom-1",
                        name = "Moss",
                        avatar = null,
                        description = "quiet",
                        personality = "calm",
                        userId = "user-1"
                    ),
                    onStartChat = {},
                    onEdit = {},
                    onDelete = { deletes++ }
                )
            }
        }

        composeRule.onNodeWithText("Moss").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除角色").performClick()

        assertEquals(1, deletes)
    }

    @Test
    fun characterRow_exposesExplicitStartChatAction() {
        var chats = 0
        composeRule.setContent {
            MaterialTheme {
                CharacterRow(
                    character = ChatCharacter.Custom(
                        id = "custom-1",
                        name = "Moss",
                        avatar = null,
                        description = "quiet",
                        personality = "calm",
                        userId = "user-1"
                    ),
                    onStartChat = { chats++ },
                    onEdit = {},
                    onDelete = {}
                )
            }
        }

        composeRule.onNodeWithText("开始对话").assertIsDisplayed().performClick()
        assertEquals(1, chats)
    }

    @Test
    fun builtInRow_canExportWithoutStartingChatOrEditing() {
        var chats = 0
        var exported: CharacterExportFormat? = null
        composeRule.setContent {
            MaterialTheme {
                CharacterRow(
                    character = ChatCharacter.BuiltIn("muse", "Muse", null, ""),
                    onStartChat = { chats++ },
                    onEdit = { error("内置角色不可编辑") },
                    onDelete = { error("内置角色不可删除") },
                    onExport = { exported = it }
                )
            }
        }
        composeRule.onNodeWithContentDescription("导出角色卡：Muse").performClick()
        composeRule.onNodeWithText(CharacterExportFormat.STANDARD_JSON.label).performClick()
        assertEquals(CharacterExportFormat.STANDARD_JSON, exported)
        assertEquals(0, chats)
        composeRule.onNodeWithText("开始对话").performClick()
        assertEquals(1, chats)
    }

    @Test
    fun emptyState_createButton_isVisibleAndActivatesCallback() {
        var creates = 0
        composeRule.setContent {
            MaterialTheme {
                EmptyState(onCreateCharacter = { creates++ })
            }
        }

        composeRule.onNodeWithText("创建角色").assertIsDisplayed().performClick()
        assertEquals(1, creates)
    }
}
