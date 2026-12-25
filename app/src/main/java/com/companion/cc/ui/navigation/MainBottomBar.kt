package com.companion.cc.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import com.companion.cc.ui.designsystem.pressableV5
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
fun MainBottomBar(currentRoute: String?, onNavigate: (String) -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val night = tokens.backdrop.isDark
    val motion = auroraMotionEnabled()
    val selection = remember(tokens.contentPrimary, night) {
        Brush.linearGradient(listOf(
            tokens.contentPrimary.copy(alpha = if (night) .22f else .12f),
            tokens.contentPrimary.copy(alpha = .04f)
        ))
    }
    GlassSurface(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = CircleShape,
        contentPadding = PaddingValues(6.dp)
    ) {
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            destinations.forEach { destination ->
                val active = currentRoute == destination.screen.route
                val ink = if (active) tokens.contentPrimary else tokens.contentSecondary
                val target = if (active) 1f else 0f
                val progress = if (motion) {
                    animateFloatAsState(target, tween(170), label = "destination").value
                } else target
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        .semantics { selected = active; role = Role.Tab }
                        .pressableV5(
                            onClick = { onNavigate(destination.screen.route) },
                            isNight = night,
                            outlineShape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (progress > 0f) {
                        Box(Modifier.matchParentSize().graphicsLayer {
                            alpha = progress
                            scaleX = .92f + .08f * progress
                        }.background(selection, CircleShape).border(.5.dp, tokens.glass.border, CircleShape))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 5.dp)) {
                        Icon(destination.icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(2.dp))
                        Text(destination.label, color = ink, style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }
        }
    }
}
