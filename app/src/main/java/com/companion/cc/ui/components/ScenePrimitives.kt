package com.companion.cc.ui.components

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import com.companion.cc.ui.theme.tactileClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Edge-attached screen chrome without a nested Material app-bar surface. */
data class SceneTopBarAction(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true
)

@Composable
fun SceneTopBar(
    title: @Composable () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    navigationContentDescription: String = "返回",
    actions: List<SceneTopBarAction> = emptyList(),
    modifier: Modifier = Modifier
) {
    V9PMTopBar(title, onNavigateBack, navigationContentDescription, actions,
        modifier.padding(top = 48.dp).statusBarsPadding())
}

enum class SceneSectionTone { Neutral, Destructive }

@Composable
fun SceneSection(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tone: SceneSectionTone = SceneSectionTone.Neutral,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title, icon, tone)
        Divider(color = colors.outlineVariant.copy(alpha = .65f), thickness = .5.dp)
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
internal fun SectionHeader(title: String, icon: ImageVector?, tone: SceneSectionTone = SceneSectionTone.Neutral) {
    val colors = MaterialTheme.colorScheme
    val destructive = tone == SceneSectionTone.Destructive
    Row(Modifier.padding(vertical = 12.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null) {
            val fill = if (destructive) colors.errorContainer else colors.primaryContainer
            val ink = if (destructive) colors.onErrorContainer else colors.onPrimaryContainer
            Icon(icon, null, modifier = Modifier.size(32.dp).background(fill, MaterialTheme.shapes.small).padding(6.dp), tint = ink)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = if (destructive) colors.error else colors.onSurface)
    }
}

enum class SceneActionTone { Primary, Secondary, Destructive }

@Composable
fun SceneAction(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    tone: SceneActionTone = SceneActionTone.Secondary
) {
    val colors = MaterialTheme.colorScheme
    val accent = when (tone) {
        SceneActionTone.Primary -> colors.onPrimaryContainer
        SceneActionTone.Secondary -> colors.onSurface
        SceneActionTone.Destructive -> colors.onErrorContainer
    }
    val background = when (tone) {
        SceneActionTone.Primary -> colors.primaryContainer
        SceneActionTone.Secondary -> Color.Transparent
        SceneActionTone.Destructive -> colors.errorContainer
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .alpha(if (enabled) 1f else .45f)
            .tactileClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .background(background)
            .testTag("scene_action_$title")
            .semantics(mergeDescendants = true) { contentDescription = title }
            .padding(PaddingValues(horizontal = 16.dp, vertical = 14.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = accent, fontWeight = FontWeight.SemiBold)
            description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = accent)
    }
}
