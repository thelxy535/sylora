package com.companion.cc.ui.memory.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class StatisticsChartsComposeTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun messageTrendSwitchesFromEmptyToDatesAndBack() {
        var days by mutableStateOf(emptyList<DailyMessageData>())
        ui.setContent { MaterialTheme { MessageTrendChart(days) } }

        ui.onNodeWithText("消息趋势").assertIsDisplayed()
        ui.onNodeWithText("暂无数据").assertIsDisplayed()

        ui.runOnIdle {
            days = listOf(DailyMessageData("06-01", 0), DailyMessageData("06-02", 3))
        }
        ui.onNodeWithText("暂无数据").assertDoesNotExist()
        ui.onNodeWithText("06-01").assertIsDisplayed()
        ui.onNodeWithText("06-02").assertIsDisplayed()

        ui.runOnIdle { days = emptyList() }
        ui.onNodeWithText("消息趋势").assertIsDisplayed()
        ui.onNodeWithText("暂无数据").assertIsDisplayed()
        ui.onNodeWithText("06-01").assertDoesNotExist()
        ui.onNodeWithText("06-02").assertDoesNotExist()
    }

    @Test
    fun emotionPieSwitchesFromEmptyToLegendAndBack() {
        var emotions by mutableStateOf(emptyMap<String, Int>())
        ui.setContent { MaterialTheme { EmotionPieChart(emotions) } }

        ui.onNodeWithText("情感分布").assertIsDisplayed()
        ui.onNodeWithText("暂无数据").assertIsDisplayed()

        ui.runOnIdle { emotions = mapOf("开心" to 2, "信任" to 1) }
        ui.onNodeWithText("暂无数据").assertDoesNotExist()
        ui.onNodeWithText("开心: 2").assertIsDisplayed()
        ui.onNodeWithText("信任: 1").assertIsDisplayed()

        ui.runOnIdle { emotions = emptyMap() }
        ui.onNodeWithText("情感分布").assertIsDisplayed()
        ui.onNodeWithText("暂无数据").assertIsDisplayed()
        ui.onNodeWithText("开心: 2").assertDoesNotExist()
        ui.onNodeWithText("信任: 1").assertDoesNotExist()
    }
}
