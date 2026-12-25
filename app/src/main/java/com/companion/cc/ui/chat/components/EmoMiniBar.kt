package com.companion.cc.ui.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Portrait
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.character.CompanionLife
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme
import java.time.LocalDateTime
import kotlinx.coroutines.flow.StateFlow

/** Only collect the HUD flows while the name disclosure is open. */
@Composable
internal fun EmoMiniBar(
    stateFlow: StateFlow<EmotionalState>,
    life: StateFlow<CompanionLife?>,
    onHistory: () -> Unit,
    onDetails: () -> Unit,
    onPortrait: (() -> Unit)?
) {
    val state by stateFlow.collectAsStateWithLifecycle()
    val presence by life.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val tokens = LocalVisualTheme.current.tokens
    GlassSurface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 192.dp).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val stage = presence?.stage
            Text(if (stage.isNullOrBlank()) state.mood.label() else "${state.mood.label()}  ·  $stage",
                style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            presence?.let {
                Text(it.activity(LocalDateTime.now()), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Meter(Icons.Default.Favorite, "好感", state.affection, tokens.chart.affection, Modifier.weight(1f))
                Meter(Icons.Default.Bolt, "精力", state.energy, tokens.status.success, Modifier.weight(1f))
                Meter(Icons.Default.Speed, "压力", state.stress, tokens.status.warning, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDetails, modifier = Modifier.weight(1f)) { Text("角色详情") }
                TextButton(onClick = onHistory, modifier = Modifier.weight(1f)) { Text("情感历史") }
                if (onPortrait != null) {
                    IconButton(onClick = onPortrait) { Icon(Icons.Default.Portrait, "角色形象") }
                }
            }
        }
    }
}

@Composable
private fun Meter(icon: ImageVector, label: String, value: Float, color: Color, modifier: Modifier) {
    val fraction = value.coerceIn(0f, 1f)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(14.dp), tint = color)
            Text("$label ${(fraction * 100).toInt()}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = 0.16f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color))
        }
    }
}
