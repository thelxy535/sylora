package com.companion.cc.ui.story

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.chat.safePrefix
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryLore
import com.companion.cc.domain.story.StoryPace
import com.companion.cc.domain.story.StoryPov
import com.companion.cc.domain.story.StoryWorld

internal val StoryPov.label: String get() = when (this) {
    StoryPov.FIRST -> "第一人称"
    StoryPov.SECOND -> "第二人称"
    StoryPov.THIRD -> "第三人称"
}

internal val StoryPace.label: String get() = when (this) {
    StoryPace.BRIEF -> "简洁"
    StoryPace.STANDARD -> "标准"
    StoryPace.RICH -> "细腻"
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
internal fun StoryDirectiveDialog(world: StoryWorld, save: (StoryPov, StoryPace, String, Boolean) -> Unit, onClose: () -> Unit) {
    val start = world.directive
    var pov by rememberSaveable(world.id) { mutableStateOf(start.pov) }
    var pace by rememberSaveable(world.id) { mutableStateOf(start.pace) }
    var tone by rememberSaveable(world.id) { mutableStateOf(start.tone) }
    var mature by rememberSaveable(world.id) { mutableStateOf(start.mature) }
    AlertDialog(onDismissRequest = onClose, title = { Text("写作设置") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("叙述视角", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StoryPov.entries.forEach { option -> FilterChip(pov == option, { pov = option }, { Text(option.label) }) }
                }
            }
            item {
                Text("推进节奏", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StoryPace.entries.forEach { option -> FilterChip(pace == option, { pace = option }, { Text(option.label) }) }
                }
            }
            item {
                OutlinedTextField(tone, { tone = it.safePrefix(StoryLimits.TONE) }, Modifier.fillMaxWidth(),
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
internal fun StoryLoreDialog(world: StoryWorld, busy: Boolean, add: (String, String) -> Unit, remove: (String) -> Unit,
    toggle: (String) -> Unit, onClose: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    if (adding) {
        var keys by rememberSaveable { mutableStateOf("") }
        var text by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { adding = false }, title = { Text("新增世界书条目") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(keys, { keys = it.safePrefix(StoryLimits.LORE_TEXT) }, Modifier.fillMaxWidth(), label = { Text("触发词（最多 ${StoryLimits.LORE_KEYS} 个）") },
                    placeholder = { Text("用逗号分隔，例如：灯塔, 潮汐") }, singleLine = true)
                OutlinedTextField(text, { text = it.safePrefix(StoryLimits.LORE_TEXT) }, Modifier.fillMaxWidth(),
                    label = { Text("设定内容") }, minLines = 3, maxLines = 6)
            }
        }, confirmButton = {
            TextButton(onClick = { add(keys, text); adding = false }, enabled = !busy && storyLoreKeys(keys).isNotEmpty() && text.isNotBlank()) { Text("加入") }
        }, dismissButton = { TextButton(onClick = { adding = false }) { Text("取消") } })
        return
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("世界书 · ${world.lore.size}/${StoryLimits.LORE}") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("正文或场面里出现触发词时，这段设定会自动补进这一轮的请求。",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item { TextButton(onClick = { adding = true }, enabled = !busy && world.lore.size < StoryLimits.LORE) { Text("新增条目") } }
            if (world.lore.isEmpty()) item {
                Text("还没有条目。可以写「灯塔 → 只在落潮时点亮」这类固定设定。", style = MaterialTheme.typography.bodySmall)
            }
            items(world.lore, key = { it.id }) { entry -> LoreRow(entry, busy, remove, toggle) }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
private fun LoreRow(entry: StoryLore, busy: Boolean, remove: (String) -> Unit, toggle: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.keys.joinToString("、"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { toggle(entry.id) }, enabled = !busy) { Text(if (entry.enabled) "停用" else "启用") }
                TextButton(onClick = { remove(entry.id) }, enabled = !busy) { Text("删除") }
            }
            Text(entry.text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

