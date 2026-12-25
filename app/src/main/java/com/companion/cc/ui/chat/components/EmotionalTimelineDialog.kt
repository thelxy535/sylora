package com.companion.cc.ui.chat.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.model.Mood
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Only moods are recorded with turns. Message importance is not a relationship measurement. */
data class EmotionalTimelinePoint(val timestamp: Long, val mood: Mood)

internal fun Mood.label() = when (this) {
    Mood.EXCITED -> "兴奋"
    Mood.HAPPY -> "开心"
    Mood.CONTENT -> "满足"
    Mood.CALM -> "平静"
    Mood.ANXIOUS -> "不安"
    Mood.SAD -> "难过"
    Mood.TIRED -> "疲倦"
}

@Composable
fun EmotionalTimelineDialog(timelineData: List<EmotionalTimelinePoint>, onDismiss: () -> Unit) {
    V9PMDialogSurface(onDismissRequest = onDismiss, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("近期心情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                V9PMIconButton(Icons.Default.Close, "关闭", onDismiss, size = 48.dp, iconSize = 20.dp)
            }
            if (timelineData.isEmpty()) {
                Text("还没有心情记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val format = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    for (point in timelineData.asReversed()) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(format.format(Date(point.timestamp)), Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(point.mood.label(), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
