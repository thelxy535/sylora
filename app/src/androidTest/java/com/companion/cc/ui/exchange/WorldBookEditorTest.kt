package com.companion.cc.ui.exchange

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.VisualCustomization
import com.companion.cc.ui.theme.AppVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WorldBookEditorTest {
    @get:Rule val ui = createComposeRule()

    @Test fun narrowEditorKeepsDraftAcrossThemesAndValidatesBeforeSaving() {
        var theme by mutableStateOf("dark")
        var entries by mutableStateOf(emptyList<CharacterBookEntry>())
        ui.setContent {
            AppVisualTheme(theme == "dark", "large", VisualCustomization(fluxTheme = theme)) {
                Box(Modifier.width(320.dp)) { WorldBookEditor(entries, true) { entries = it } }
            }
        }
        ui.onNodeWithText("新增词条").performClick()
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("钟楼在河边")
        ui.runOnIdle { theme = "light" }
        ui.onNodeWithText("保存词条").performScrollTo().performClick()
        ui.onNodeWithText("非常驻词条需要关键词").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { theme = "glacier" }
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextInput("河边、钟楼、钟楼")
        ui.onNodeWithText("保存词条").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(listOf("河边", "钟楼"), entries.single().keys)
            theme = "dawn"
        }
        ui.onNodeWithText("钟楼在河边").assertIsDisplayed()
        ui.onNodeWithText("删除").performClick()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("钟楼在河边").assertIsDisplayed()
    }
}
