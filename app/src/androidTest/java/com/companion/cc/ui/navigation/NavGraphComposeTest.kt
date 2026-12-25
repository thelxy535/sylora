package com.companion.cc.ui.navigation

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NavGraphComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bottomBar_changesSelectionAcrossAllFourTabsAtNarrowWidth() {
        var route by mutableStateOf(Screen.Home.route)
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    MainBottomBar(route) { route = it }
                }
            }
        }
        composeRule.onNodeWithText("消息").assertIsSelected()
        for ((label, screen) in listOf(
            "角色" to Screen.CharacterList, "记忆" to Screen.MemoryHub,
            "设置" to Screen.Settings, "消息" to Screen.Home
        )) {
            composeRule.onNodeWithText(label).assertIsDisplayed().assertIsNotSelected().performClick()
            composeRule.onNodeWithText(label).assertIsSelected()
            org.junit.Assert.assertEquals(screen.route, route)
        }
    }

    @Test
    fun invalidRouteScreen_backButtonInvokesCallback() {
        var navigatedBack = false
        composeRule.setContent {
            MaterialTheme {
                InvalidRouteScreen(
                    argumentName = "companionId",
                    onNavigateBack = { navigatedBack = true }
                )
            }
        }

        composeRule.onNodeWithText("返回").performClick()

        assertTrue(navigatedBack)
    }
}
