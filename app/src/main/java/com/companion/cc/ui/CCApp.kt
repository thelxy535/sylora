package com.companion.cc.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.companion.cc.ui.navigation.MainTabNavigation
import com.companion.cc.ui.navigation.NavGraph
import com.companion.cc.ui.navigation.Screen
import com.companion.cc.ui.navigation.chatRoutes
import com.companion.cc.ui.navigation.mainBottomBarRoutes
import com.companion.cc.ui.navigation.shouldShowMainBottomBar
import com.companion.cc.ui.components.V7TopStatusBar
import com.companion.cc.ui.theme.AppBackdropHost
import com.companion.cc.ui.theme.VisualRoute
import com.companion.cc.ui.components.ThemeModeV7

@Composable
fun CCApp(
    themeMode: String = "system",
    openMemoryInboxCompanionId: String? = null,
    openCompanionId: String? = null,
    onThemeModeChange: (String) -> Unit = {}
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    if (currentRoute == Screen.Home.route) {
        com.companion.cc.ui.update.HomeUpdateNotice()
    }
    val visibleEntries by navController.visibleEntries.collectAsState()
    val showMainBottomBar = shouldShowMainBottomBar(
        currentRoute = currentRoute,
        visibleRoutes = visibleEntries.map { it.destination.route }
    )

    val rootRoute = when {
        currentRoute == Screen.Groups.route || currentRoute in chatRoutes -> VisualRoute.CHAT
        currentRoute == null || currentRoute == Screen.Home.route || currentRoute == Screen.Splash.route -> VisualRoute.HOME
        else -> VisualRoute.UTILITY
    }
    val rootCompanionId = backStackEntry?.arguments?.getString("companionId")
        ?: backStackEntry?.arguments?.getString("characterId")
        ?: backStackEntry?.arguments?.getString("id")

    AppBackdropHost(
        route = rootRoute,
        companionId = rootCompanionId,
        mainTab = currentRoute in mainBottomBarRoutes,
        modifier = androidx.compose.ui.Modifier.fillMaxSize()
    ) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
            contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (showMainBottomBar) {
                    MainTabNavigation(navController, currentRoute)
                }
            }
        ) { paddingValues ->
            NavGraph(
                navController = navController,
                contentPadding = paddingValues,
                openMemoryInboxCompanionId = openMemoryInboxCompanionId,
                openCompanionId = openCompanionId
            )

            if (currentRoute != null && currentRoute != Screen.Splash.route) {
                V7TopStatusBar(
                    themeMode = ThemeModeV7.entries.firstOrNull { it.name.equals(themeMode, ignoreCase = true) }
                        ?: ThemeModeV7.SYSTEM,
                    onThemeModeChange = { mode -> onThemeModeChange(mode.name.lowercase()) },
                    modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                )
            }
        }
    }
}
