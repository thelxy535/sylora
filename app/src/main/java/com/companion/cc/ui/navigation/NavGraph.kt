package com.companion.cc.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.AuroraCurves
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.chat.NaturalChatScreen
import com.companion.cc.ui.companion.CompanionDetailScreen
import com.companion.cc.ui.data.ImmersiveDataManagementScreen
import com.companion.cc.ui.favorites.FavoritesScreen
import com.companion.cc.ui.home.ImmersiveHomeScreen
import com.companion.cc.ui.memory.MemoryTreeScreen
import com.companion.cc.ui.memory.MemoryReviewScreen
import com.companion.cc.ui.memory.MemoryLibraryScreen
import com.companion.cc.ui.memory.MemoryDetailScreen
import com.companion.cc.ui.memory.MemoryRetrievalTraceScreen
import com.companion.cc.ui.memory.MemoryHubScreen
import com.companion.cc.ui.onboarding.SetupAction
import com.companion.cc.ui.settings.SettingsScreen
import com.companion.cc.ui.splash.SplashScreen
import com.companion.cc.ui.stats.ImmersiveStatsScreen
import com.companion.cc.ui.theme.VisualRoute
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.theme.VisualScene

private fun NavHostController.openSetup(action: SetupAction) {
    if (currentDestination?.route == Screen.Settings.route) return
    navigate(Screen.Settings.route)
    currentBackStackEntry?.savedStateHandle?.set("setupAction", action)
}

private fun NavHostController.openMessage(character: ChatCharacter, messageId: String) {
    val route = if (character.isCustom()) Screen.CustomCharacterChat.createRoute(character.id)
        else Screen.Chat.createRoute(character.id)
    navigate(route)
    currentBackStackEntry?.savedStateHandle?.set("initialMessageId", messageId)
}

// Keep the conversation title and the home hero in the same upper focal area.
private val conversationPivot = TransformOrigin(.5f, .28f)
private const val HomeDepth = 1.035f
private const val ChatDepth = .97f

// Use the same crossfade when restoring a tab or popping back to Home.
private val tabEnter = fadeIn(tween(AuroraDuration.Select, easing = AuroraCurves.M3Emphasized))
private val tabExit = fadeOut(tween(AuroraDuration.Select, easing = AuroraCurves.M3Emphasized))

private fun conversationEnter(from: Float, duration: Int) =
    fadeIn(tween(AuroraDuration.Select, delayMillis = AuroraDuration.Press / 2)) +
        scaleIn(tween(duration, easing = AuroraCurves.M3Emphasized), from, conversationPivot)

private fun conversationExit(to: Float) = fadeOut(tween(AuroraDuration.Fade)) +
    scaleOut(tween(AuroraDuration.Select), to, conversationPivot)

@Composable
fun NavGraph(
    navController: NavHostController,
    contentPadding: PaddingValues = PaddingValues(),
    openMemoryInboxCompanionId: String? = null,
    openCompanionId: String? = null
) {
    val riseOffsetPx = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.roundToPx() }
    val motion = com.companion.cc.ui.designsystem.auroraMotionEnabled()
    // Inset only tab content: the outgoing launch mark stays at the window center as the bar enters.
    val tabModifier = Modifier.padding(contentPadding)
    NavHost(
        navController = navController,
        modifier = Modifier.fillMaxSize(),
        startDestination = Screen.Splash.route,
        enterTransition = {
            when {
                !motion -> EnterTransition.None
                initialState.destination.route == Screen.Splash.route -> fadeIn(tween(AuroraDuration.Rise))
                initialState.destination.route == Screen.Home.route && targetState.destination.route in chatRoutes ->
                    conversationEnter(ChatDepth, AuroraDuration.Rise)
                initialState.destination.route in mainBottomBarRoutes && targetState.destination.route in mainBottomBarRoutes -> tabEnter
                targetState.destination.route in mainBottomBarRoutes -> fadeIn(tween(AuroraDuration.Select, delayMillis = AuroraDuration.Fade / 2))
                else -> fadeIn(tween(AuroraDuration.Select, delayMillis = AuroraDuration.Fade / 2)) + slideInVertically(
                    tween(AuroraDuration.Rise, easing = AuroraCurves.M3Emphasized)
                ) { riseOffsetPx }
            }
        },
        exitTransition = {
            when {
                !motion -> ExitTransition.None
                initialState.destination.route == Screen.Home.route && targetState.destination.route in chatRoutes ->
                    conversationExit(HomeDepth)
                initialState.destination.route in mainBottomBarRoutes && targetState.destination.route in mainBottomBarRoutes -> tabExit
                else -> fadeOut(tween(AuroraDuration.Fade))
            }
        },
        popEnterTransition = {
            when {
                !motion -> EnterTransition.None
                initialState.destination.route in chatRoutes && targetState.destination.route == Screen.Home.route ->
                    conversationEnter(HomeDepth, AuroraDuration.Select)
                initialState.destination.route in mainBottomBarRoutes && targetState.destination.route in mainBottomBarRoutes -> tabEnter
                else -> fadeIn(tween(AuroraDuration.Select, delayMillis = AuroraDuration.Fade / 2))
            }
        },
        popExitTransition = {
            when {
                !motion -> ExitTransition.None
                initialState.destination.route in chatRoutes && targetState.destination.route == Screen.Home.route ->
                    conversationExit(ChatDepth)
                initialState.destination.route in mainBottomBarRoutes && targetState.destination.route in mainBottomBarRoutes -> tabExit
                initialState.destination.route in mainBottomBarRoutes -> fadeOut(tween(AuroraDuration.Fade))
                else -> fadeOut(tween(AuroraDuration.Fade)) + slideOutVertically(
                    tween(AuroraDuration.Select, easing = AuroraCurves.M3Emphasized)
                ) { riseOffsetPx }
            }
        }
    ) {
        composable(Screen.Splash.route) {
            val deepLink = openMemoryInboxCompanionId?.takeIf { it.isNotBlank() }
                ?.let(Screen.MemoryReview::createRoute)
                ?: openCompanionId?.takeIf { it.isNotBlank() }?.let(Screen.Chat::createRoute)
            SplashScreen(hasDeepLink = deepLink != null) { action ->
                if (navController.currentDestination?.route != Screen.Splash.route) return@SplashScreen
                navController.navigate(deepLink ?: Screen.Home.route) {
                    popUpTo(Screen.Splash.route) { inclusive = true }
                }
                if (action != null && deepLink == null) {
                    navController.openSetup(action)
                }
            }
        }

        composable(Screen.Home.route) {
            VisualScene(route = VisualRoute.HOME, modifier = tabModifier) {
                ImmersiveHomeScreen(
                    onGroups = { navController.navigateSafely(Screen.Groups.route) },
                    onStoryWorld = { navController.navigateSafely(Screen.StoryWorld.route) },
                    onOpenModels = { navController.openSetup(SetupAction.DOWNLOAD) },
                    onMessageSelected = navController::openMessage,
                    onCompanionSelected = { companionId ->
                        navController.navigate(Screen.Chat.createRoute(companionId))
                    },
                    onCustomCharacterSelected = { characterId ->
                        navController.navigate(Screen.CustomCharacterChat.createRoute(characterId))
                    },
                    onNavigateToCharacterList = {
                        navController.navigateTopLevel(Screen.CharacterList.route)
                    }
                )
            }
        }

        composable(Screen.Groups.route) {
            VisualScene(route = VisualRoute.CHAT) {
                com.companion.cc.ui.group.GroupScreen(
                    onBack = { navController.navigateUp() },
                    onPrivate = { character ->
                        val route = if (character.isCustom()) Screen.CustomCharacterChat.createRoute(character.id)
                            else Screen.Chat.createRoute(character.id)
                        navController.navigateSafely(route)
                    }
                )
            }
        }

        composable(Screen.StoryWorld.route) {
            VisualScene(route = VisualRoute.CHAT) {
                com.companion.cc.ui.story.StoryWorldScreen(onBack = { navController.navigateUp() })
            }
        }

        composable(Screen.Chat.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.CHAT, companionId = companionId) {
                NaturalChatScreen(
                    onOpenModels = { navController.openSetup(SetupAction.DOWNLOAD) },
                    initialMessageId = androidx.compose.runtime.remember(backStackEntry) {
                        backStackEntry.savedStateHandle.remove<String>("initialMessageId")
                    },
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() },
                     onNavigateToMemory = { navController.navigateSafely(Screen.Memory.createRoute(companionId)) },
                     onNavigateToTrace = { navController.navigateSafely(Screen.MemoryRetrievalTrace.createRoute(companionId, it)) },
                     onNavigateToReview = { navController.navigateSafely(Screen.MemoryReview.createRoute(companionId)) },
                     onNavigateToStats = { navController.navigateSafely(Screen.Stats.createRoute(companionId)) },
                     onNavigateToData = { navController.navigateSafely(Screen.DataManagement.createRoute(companionId)) },
                     onNavigateToFavorites = { navController.navigateSafely(Screen.Favorites.createRoute(companionId)) },
                    onNavigateToCompanionDetail = { navController.navigate(Screen.CompanionDetail.createRoute(companionId)) }
                )
            }
        }

        composable(Screen.Settings.route) { entry ->
            VisualScene(route = VisualRoute.UTILITY, modifier = tabModifier) {
                val setup = androidx.compose.runtime.remember(entry) {
                    entry.savedStateHandle.remove<SetupAction>("setupAction")
                }
                SettingsScreen(initialSetup = setup)
            }
        }

        composable(Screen.MemoryHub.route) {
            VisualScene(route = VisualRoute.UTILITY, modifier = tabModifier) {
                MemoryHubScreen(
                    onOpenMessage = navController::openMessage,
                    onOpenMemory = { id -> navController.navigate(Screen.MemoryLibrary.createRoute(id)) },
                    onOpenTree = { id -> navController.navigate(Screen.Memory.createRoute(id)) },
                    onOpenReview = { id -> navController.navigate(Screen.MemoryReview.createRoute(id)) },
                    onOpenFavorites = { id -> navController.navigate(Screen.Favorites.createRoute(id)) },
                    onOpenDetail = { companionId, nodeId ->
                        navController.navigate(Screen.MemoryDetail.createRoute(companionId, nodeId))
                    }
                )
            }
        }

        composable(Screen.Memory.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                MemoryTreeScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() },
                    onNavigateToReview = { navController.navigate(Screen.MemoryReview.createRoute(companionId)) },
                    onNavigateToLibrary = { navController.navigate(Screen.MemoryLibrary.createRoute(companionId)) },
                    onNavigateToDetail = { nodeId ->
                        navController.navigate(Screen.MemoryDetail.createRoute(companionId, nodeId))
                    }
                )
            }
        }

        composable(Screen.MemoryReview.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                MemoryReviewScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.MemoryLibrary.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                MemoryLibraryScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() },
                    onOpenDetail = { nodeId -> navController.navigate(Screen.MemoryDetail.createRoute(companionId, nodeId)) }
                )
            }
        }

        composable(Screen.MemoryDetail.route) { backStackEntry ->
            val nodeId = routeArgumentOrNull(backStackEntry.arguments?.getString("nodeId"))
            val companionId = routeArgumentOrNull(backStackEntry.arguments?.getString("companionId"))
            if (nodeId == null) {
                InvalidRouteScreen("nodeId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                MemoryDetailScreen(
                    companionId = companionId,
                    nodeId = nodeId,
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.MemoryRetrievalTrace.route) { backStackEntry ->
            val traceId = routeArgumentOrNull(backStackEntry.arguments?.getString("traceId"))
            val companionId = routeArgumentOrNull(backStackEntry.arguments?.getString("companionId"))
            if (traceId == null) {
                InvalidRouteScreen("traceId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                MemoryRetrievalTraceScreen(
                    companionId = companionId,
                    traceId = traceId,
                    onNavigateBack = { navController.navigateUp() },
                    onOpenDetail = { nodeId ->
                        navController.navigate(Screen.MemoryDetail.createRoute(companionId, nodeId))
                    }
                )
            }
        }

        composable(Screen.Stats.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                ImmersiveStatsScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.DataManagement.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                ImmersiveDataManagementScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.Favorites.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                FavoritesScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.CompanionDetail.route) { backStackEntry ->
            val companionId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("companionId")
            )
            if (companionId == null) {
                InvalidRouteScreen("companionId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = companionId) {
                CompanionDetailScreen(
                    companionId = companionId,
                    onNavigateBack = { navController.navigateUp() },
                    onStartChat = { id ->
                        val previous = navController.previousBackStackEntry
                        val previousId = when (previous?.destination?.route) {
                            Screen.Chat.route -> previous.arguments?.getString("companionId")
                            Screen.CustomCharacterChat.route -> previous.arguments?.getString("characterId")
                            else -> null
                        }
                        if (previousId == id) navController.navigateUp()
                        else navController.navigateSafely(Screen.Chat.createRoute(id))
                    },
                    onEditCharacter = { navController.navigateSafely(Screen.CharacterEdit.createRoute(it)) },
                    extraActions = { com.companion.cc.ui.exchange.ContentExchangeEntry(it.id) }
                )
            }
        }

        composable(Screen.CharacterList.route) {
            VisualScene(route = VisualRoute.UTILITY, modifier = tabModifier) {
                com.companion.cc.ui.character.CharacterListScreen(
                    onNavigateBack = { navController.navigateUp() },
                    onCreateCharacter = { navController.navigate(Screen.CharacterCreate.route) },
                    onOpenDetail = { navController.navigateSafely(Screen.CompanionDetail.createRoute(it)) },
                    onEditCharacter = { characterId ->
                        navController.navigate(Screen.CharacterEdit.createRoute(characterId))
                    },
                    onDeleteCharacter = { characterId ->
                        navController.navigate(Screen.CharacterFarewell.createRoute(characterId))
                    },
                    onStartChat = { navController.navigateSafely(Screen.Chat.createRoute(it)) }
                )
            }
        }

        composable(Screen.CharacterFarewell.route) { backStackEntry ->
            val characterId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("characterId")
            )
            if (characterId == null) {
                InvalidRouteScreen("characterId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = characterId) {
                com.companion.cc.ui.character.CharacterFarewellScreen(
                    characterId = characterId,
                    onNavigateBack = { navController.navigateUp() },
                    onOpenCapsuleVault = {
                        navController.navigate(Screen.MemoryCapsuleVault.route)
                    }
                )
            }
        }

        composable(Screen.MemoryCapsuleVault.route) {
            VisualScene(route = VisualRoute.UTILITY) {
                com.companion.cc.ui.character.MemoryCapsuleVaultScreen(
                    onNavigateBack = { navController.navigateUp() },
                    onOpenRevival = { navController.navigate(Screen.CharacterRevival.route) }
                )
            }
        }

        composable(Screen.CharacterRevival.route) {
            VisualScene(route = VisualRoute.UTILITY) {
                com.companion.cc.ui.character.CharacterRevivalScreen(
                    onNavigateBack = { navController.navigateUp() }
                )
            }
        }

        composable(Screen.CustomCharacterChat.route) { backStackEntry ->
            val characterId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("characterId")
            )
            if (characterId == null) {
                InvalidRouteScreen("characterId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.CHAT, companionId = characterId) {
                NaturalChatScreen(
                    onOpenModels = { navController.openSetup(SetupAction.DOWNLOAD) },
                    initialMessageId = androidx.compose.runtime.remember(backStackEntry) {
                        backStackEntry.savedStateHandle.remove<String>("initialMessageId")
                    },
                    companionId = characterId,
                    onNavigateBack = { navController.navigateUp() },
                    onNavigateToMemory = { navController.navigateSafely(Screen.Memory.createRoute(characterId)) },
                    onNavigateToTrace = { navController.navigateSafely(Screen.MemoryRetrievalTrace.createRoute(characterId, it)) },
                    onNavigateToReview = { navController.navigateSafely(Screen.MemoryReview.createRoute(characterId)) },
                    onNavigateToStats = { navController.navigateSafely(Screen.Stats.createRoute(characterId)) },
                    onNavigateToData = { navController.navigateSafely(Screen.DataManagement.createRoute(characterId)) },
                    onNavigateToFavorites = { navController.navigateSafely(Screen.Favorites.createRoute(characterId)) },
                    onNavigateToCompanionDetail = { navController.navigateSafely(Screen.CompanionDetail.createRoute(characterId)) }
                )
            }
        }

        composable(Screen.CharacterTestChat.route) {
            com.companion.cc.ui.character.CharacterTestChatScreen(onNavigateBack = { navController.navigateUp() })
        }

        composable(Screen.CharacterCreate.route) {
            VisualScene(route = VisualRoute.UTILITY) {
                com.companion.cc.ui.character.CharacterCustomizationScreen(
                    characterId = null,
                    onNavigateBack = { navController.navigateUp() },
                    onTestChat = { navController.navigate(Screen.CharacterTestChat.route) }
                )
            }
        }

        composable(Screen.CharacterEdit.route) { backStackEntry ->
            val characterId = routeArgumentOrNull(
                backStackEntry.arguments?.getString("characterId")
            )
            if (characterId == null) {
                InvalidRouteScreen("characterId", onNavigateBack = { navController.navigateUp() })
                return@composable
            }
            VisualScene(route = VisualRoute.UTILITY, companionId = characterId) {
                com.companion.cc.ui.character.CharacterCustomizationScreen(
                    characterId = characterId,
                    onNavigateBack = { navController.navigateUp() },
                    onTestChat = { navController.navigate(Screen.CharacterTestChat.route) }
                )
            }
        }
    }
}

@Composable
internal fun InvalidRouteScreen(
    argumentName: String,
    onNavigateBack: () -> Unit
) {
    Column(
        modifier = androidx.compose.ui.Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
    ) {
        Text(
            text = "无效的导航参数：$argumentName",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = androidx.compose.ui.Modifier.height(16.dp))
        V9PMActionButton(
            label = "返回",
            onClick = onNavigateBack,
            modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
            height = 44.dp
        )
    }
}
