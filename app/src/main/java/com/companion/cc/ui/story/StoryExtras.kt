package com.companion.cc.ui.story

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.story.StoryDirective
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryLore
import com.companion.cc.domain.story.StoryPace
import com.companion.cc.domain.story.StoryPov
import com.companion.cc.domain.story.StoryWorld

/** 写作设置：视角、节奏、额外要求与尺度。 */
@Composable
@androidx.compose.material3.ExperimentalMaterial3Api
internal fun StoryDirectiveDialog(world: StoryWorld, save: (StoryPov, StoryPace, String, Boolean) -> Unit, onClose: () -> Unit) {
    val start = world.directive
    var pov by remember(world.id) { mutableStateOf(start.pov) }
    var pace by remember(world.id) { mutableStateOf(start.pace) }
    var tone by remember(world.id) { mutableStateOf(start.tone) }
    var mature by remember(world.id) { mutableStateOf(start.mature) }
    AlertDialog(onDismissRequest = onClose, title = { Text("写作设置") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("叙述视角", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(pov == StoryPov.SECOND, { pov = StoryPov.SECOND }, { Text("第二人称") })
                    FilterChip(pov == StoryPov.FIRST, { pov = StoryPov.FIRST }, { Text("第一人称") })
                    FilterChip(pov == StoryPov.THIRD, { pov = StoryPov.THIRD }, { Text("第三人称") })
                }
            }
            item {
                Text("推进节奏", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(pace == StoryPace.BRIEF, { pace = StoryPace.BRIEF }, { Text("简洁") })
                    FilterChip(pace == StoryPace.STANDARD, { pace = StoryPace.STANDARD }, { Text("标准") })
                    FilterChip(pace == StoryPace.RICH, { pace = StoryPace.RICH }, { Text("细腻") })
                }
            }
            item {
                OutlinedTextField(tone, { tone = it.take(StoryLimits.TONE) }, Modifier.fillMaxWidth(),
                    label = { Text("额外要求（选填）") },
                    placeholder = { Text("例如：多用对白，少写心理；保持冷幽默。") }, minLines = 2, maxLines = 4)
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("成人向内容", style = MaterialTheme.typography.labelLarge)
                        Text("允许暴力、情欲等成人描写，仍受模型自身策略限制。",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = mature, onCheckedChange = { mature = it })
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { save(pov, pace, tone, mature); onClose() }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

/** 世界书：关键词命中时把设定补进请求。 */
@Composable
@androidx.compose.material3.ExperimentalMaterial3Api
internal fun StoryLoreDialog(world: StoryWorld, add: (String, String) -> Unit, remove: (String) -> Unit,
    toggle: (String) -> Unit, onClose: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    if (adding) {
        var keys by rememberSaveable { mutableStateOf("") }
        var text by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { adding = false }, title = { Text("新增世界书条目") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(keys, { keys = it }, Modifier.fillMaxWidth(), label = { Text("触发词") },
                    placeholder = { Text("用逗号分隔，例如：灯塔, 潮汐") }, singleLine = true)
                OutlinedTextField(text, { text = it.take(StoryLimits.LORE_TEXT) }, Modifier.fillMaxWidth(),
                    label = { Text("设定内容") }, minLines = 3, maxLines = 6)
            }
        }, confirmButton = {
            TextButton(onClick = { add(keys, text); adding = false }, enabled = keys.isNotBlank() && text.isNotBlank()) { Text("加入") }
        }, dismissButton = { TextButton(onClick = { adding = false }) { Text("取消") } })
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("世界书 · ${world.lore.size}/${StoryLimits.LORE}") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("正文里出现触发词时，这段设定会自动补进这一轮的请求。",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (world.lore.isEmpty()) {
                Text("还没有条目。可以写「灯塔 → 只在落潮时点亮」这类固定设定。", style = MaterialTheme.typography.bodySmall)
            } else LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(world.lore, key = { it.id }) { entry -> LoreRow(entry, remove, toggle) }
            }
            TextButton(onClick = { adding = true }, enabled = world.lore.size < StoryLimits.LORE) { Text("新增条目") }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
private fun LoreRow(entry: StoryLore, remove: (String) -> Unit, toggle: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.keys.joinToString("、"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { toggle(entry.id) }) { Text(if (entry.enabled) "停用" else "启用") }
                TextButton(onClick = { remove(entry.id) }) { Text("删除") }
            }
            Text(entry.text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 我接下来可以做什么：点击填入输入框。 */
@Composable
@androidx.compose.material3.ExperimentalMaterial3Api
internal fun SuggestionRow(suggestions: List<String>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        suggestions.take(StoryLimits.SUGGESTIONS).forEach { suggestion ->
            AssistChip(onClick = { onPick(suggestion) }, label = {
                Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(160.dp))
            })
        }
    }
}
