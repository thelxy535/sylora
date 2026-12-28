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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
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
    fun rapidTabChangesKeepOneHomeAndOnlyTheLastDestination() {
        lateinit var nav: NavHostController
        composeRule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Home.route) {
                mainBottomBarRoutes.forEach { route -> composable(route) { } }
            }
        }
        composeRule.runOnIdle {
            val home = nav.currentBackStackEntry
            val tabs = listOf(Screen.CharacterList, Screen.MemoryHub, Screen.Settings)
            for (tab in tabs + tabs.reversed() + Screen.Settings) {
                nav.navigateTopLevel(tab.route)
                assertEquals(tab.route, nav.currentDestination?.route)
                assertEquals(home, nav.previousBackStackEntry)
                val current = nav.currentBackStackEntry
                nav.navigateTopLevel(tab.route)
                assertTrue(current === nav.currentBackStackEntry)
            }
            nav.navigateTopLevel(Screen.Home.route)
            assertTrue(home === nav.currentBackStackEntry)
            assertEquals(null, nav.previousBackStackEntry)
        }
    }

    @Test
    fun duringTabTransitionOnlyTheLastTapOpensAfterResume() {
        lateinit var nav: NavHostController
        val visited = mutableListOf<String>()
        composeRule.setContent {
            nav = rememberNavController()
            val entry by nav.currentBackStackEntryAsState()
            NavHost(nav, startDestination = Screen.Home.route) {
                mainBottomBarRoutes.forEach { route -> composable(route) { } }
            }
            MainTabNavigation(nav, entry?.destination?.route)
        }
        composeRule.runOnIdle {
            nav.addOnDestinationChangedListener { _, dest, _ -> visited += requireNotNull(dest.route) }
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("角色").performClick()
        composeRule.mainClock.advanceTimeBy(64)
        composeRule.onNodeWithText("设置").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("记忆").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("记忆").assertIsSelected()
        composeRule.runOnIdle { assertEquals(Screen.CharacterList.route, nav.currentDestination?.route) }
        composeRule.mainClock.autoAdvance = true
        composeRule.runOnIdle {
            assertEquals(listOf(Screen.Home.route, Screen.CharacterList.route, Screen.MemoryHub.route), visited)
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
