package com.companion.cc.ui.navigation

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import com.companion.cc.ui.designsystem.selectionMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BubbleChart
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.withResumed
import androidx.navigation.NavHostController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.components.SyloraSymbol
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme

private data class TopLevelDestination(val screen: Screen, val label: String, val icon: ImageVector)

private val destinations = listOf(
    TopLevelDestination(Screen.Home, "消息", Icons.Outlined.ChatBubbleOutline),
    TopLevelDestination(Screen.CharacterList, "角色", Icons.Outlined.AccountCircle),
    TopLevelDestination(Screen.MemoryHub, "记忆", Icons.Outlined.BubbleChart),
    TopLevelDestination(Screen.Settings, "设置", Icons.Outlined.Tune)
)

@Composable
internal fun MainTabNavigation(nav: NavHostController, currentRoute: String?) {
    // NavHost resumes the target when its transition ends. Keep only the latest tap meanwhile.
    var pending by remember { mutableStateOf<String?>(null) }
    val target = pending
    if (target != null) {
        LaunchedEffect(target) {
            val entry = nav.currentBackStackEntry
            if (entry != null && entry.destination.route in mainBottomBarRoutes) {
                entry.lifecycle.withResumed {
                    if (nav.currentBackStackEntry === entry && pending == target) nav.navigateTopLevel(target)
                }
            }
            if (pending == target) pending = null
        }
    }
    MainBottomBar(target ?: currentRoute) { route ->
        pending = route.takeUnless { it == nav.currentDestination?.route }
    }
}

@Composable
fun MainBottomBar(currentRoute: String?, onNavigate: (String) -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val night = tokens.backdrop.isDark
    val colors = MaterialTheme.colorScheme
    val index = destinations.indexOfFirst { it.screen.route == currentRoute }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val gutter = if (LocalConfiguration.current.screenWidthDp < 360) 8.dp else 16.dp
    val labelStyle = MaterialTheme.typography.labelSmall
    val labelCap = with(LocalDensity.current) { 24.dp.toSp() }
    val selection = if (index >= 0) selectionMotion(index.toFloat()) else null
    GlassSurface(
        modifier = Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 560.dp).fillMaxWidth()
            .navigationBarsPadding().padding(horizontal = gutter, vertical = 6.dp),
        shape = CircleShape,
        contentPadding = PaddingValues(6.dp)
    ) {
        // One lens follows the destination; the four hit areas and labels stay fixed.
        if (index >= 0) {
            Box(Modifier.matchParentSize()) {
                Box(Modifier.fillMaxWidth(1f / destinations.size).fillMaxHeight().graphicsLayer {
                    translationX = size.width * (selection?.value ?: index.toFloat()) * (if (rtl) -1f else 1f)
                }.background(colors.primaryContainer, CircleShape).border(.5.dp, tokens.glass.border, CircleShape)
                    .drawWithCache {
                        val edge = Brush.horizontalGradient(listOf(Color.Transparent, tokens.accent.copy(alpha = .8f), Color.Transparent))
                        onDrawWithContent {
                            drawContent()
                            drawLine(edge, Offset(size.width * .18f, 1.dp.toPx()),
                                Offset(size.width * .82f, 1.dp.toPx()), 1.dp.toPx())
                        }
                    })
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            destinations.forEach { destination ->
                val active = currentRoute == destination.screen.route
                val ink = if (active) colors.onPrimaryContainer else tokens.contentSecondary
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        .semantics { selected = active; role = Role.Tab }
                        .pressableV5(
                            onClick = { onNavigate(destination.screen.route) },
                            isNight = night,
                            outlineShape = CircleShape, role = Role.Tab
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 5.dp)) {
                        // Crossing an intermediate tab must not pulse its icon as if it were selected.
                        SyloraSymbol(destination.icon, destination.label, Modifier.size(22.dp).clearAndSetSemantics { }, ink)
                        Spacer(Modifier.height(2.dp))
                        Text(destination.label, color = ink, style = labelStyle,
                            fontSize = if (labelStyle.fontSize > labelCap) labelCap else labelStyle.fontSize,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }
        }
    }
}
