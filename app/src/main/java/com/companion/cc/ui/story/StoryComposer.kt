package com.companion.cc.ui.story

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.chat.safePrefix
import com.companion.cc.domain.story.StoryIntent
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryWorld
import com.companion.cc.ui.components.V9PMIconButton

@Composable
internal fun StoryComposer(world: StoryWorld, state: StoryWorldUi, host: StoryStageHost, player: String,
    onDiscard: () -> Unit, onUndo: () -> Unit) {
    val pending = world.pending
    val recorded = pending ?: world.turns.lastOrNull()?.action
    var seen by rememberSaveable { mutableStateOf(recorded?.id) }
    var line by rememberSaveable { mutableStateOf("") }
    var passNote by rememberSaveable { mutableStateOf("") }
    var intent by rememberSaveable { mutableStateOf(StoryIntent.SPEAK) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    val targets = remember(world.cast, world.playerId, world.scene) { world.cast.filter { world.maySpeak(it.id) } }
    val target = targets.find { it.id == targetId }
    LaunchedEffect(targetId, target) { if (target == null) targetId = null }
    // Only a persisted action consumes its own draft. Passing never consumes unsent dialogue.
    LaunchedEffect(recorded?.id) {
        if (recorded != null && seen != recorded.id && recorded.actorId == world.playerId && recorded.intent == intent) {
            if (intent == StoryIntent.PASS) passNote = "" else if (line.trim() == recorded.text) line = ""
        }
        seen = recorded?.id
    }
    LaunchedEffect(state.draftAction) {
        val action = state.draftAction ?: return@LaunchedEffect
        if (action.actorId != world.playerId) return@LaunchedEffect
        intent = action.intent
        targetId = action.targetId
        if (intent == StoryIntent.PASS) passNote = action.text else line = action.text
        host.consumeDraftAction()
    }
    val focus = LocalFocusManager.current
    val editing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Surface(tonalElevation = 2.dp, shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
            when {
                state.busy -> Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(Modifier.weight(1f))
                    if (pending != null) TextButton(onClick = host.stop) { Text("停止") }
                }
                pending != null -> PendingControls(pending.id, pending.text, host, onDiscard)
                world.turns.size >= StoryLimits.TURNS -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("存档已满，仍可阅读或分支。", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onUndo) { Text("撤回上一回") }
                }
                else -> {
                    val passing = intent == StoryIntent.PASS
                    val input = if (passing) passNote else line
                    if (!editing && !passing && line.isEmpty() && world.suggestions.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            world.suggestions.take(2).forEach { suggestion ->
                                OutlinedButton(onClick = { line = suggestion; intent = StoryIntent.ACT; targetId = null },
                                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        var modes by remember { mutableStateOf(false) }
                        Box {
                            FilledTonalButton(onClick = { modes = true }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(intent.label) }
                            DropdownMenu(expanded = modes, onDismissRequest = { modes = false }) {
                                StoryIntent.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.hint()) }, onClick = { intent = option; modes = false })
                                }
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            if (intent == StoryIntent.SPEAK && targets.isNotEmpty()) {
                                var open by remember { mutableStateOf(false) }
                                TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Text(target?.name ?: "对谁说", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                    DropdownMenuItem(text = { Text("不指定") }, onClick = { targetId = null; open = false })
                                    targets.forEach { actor ->
                                        DropdownMenuItem(text = { Text(actor.name) }, onClick = { targetId = actor.id; open = false })
                                    }
                                }
                            }
                        }
                        if (input.isNotEmpty()) Text("${input.length}/${StoryLimits.ACTION}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else if (world.turns.isNotEmpty()) TextButton(onClick = onUndo, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("撤回上一回", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(input, {
                            val value = it.safePrefix(StoryLimits.ACTION)
                            if (passing) passNote = value else line = value
                        }, Modifier.weight(1f), placeholder = {
                            Text(if (passing) "留空让故事继续" else "$player 要做什么？", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }, maxLines = if (editing) 2 else 3, shape = RoundedCornerShape(16.dp))
                        val canSend = passing || input.isNotBlank()
                        V9PMIconButton(Icons.Outlined.Send, "继续", onClick = {
                            focus.clearFocus()
                            host.submit(intent, input, target?.id.takeIf { intent == StoryIntent.SPEAK })
                        }, enabled = canSend, selected = canSend)
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingControls(id: String, text: String, host: StoryStageHost, discard: () -> Unit) {
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    var revised by rememberSaveable(id) { mutableStateOf(text) }
    if (editing) {
        OutlinedTextField(revised, { revised = it.safePrefix(StoryLimits.ACTION) }, Modifier.fillMaxWidth(),
            label = { Text("修改这条行动") }, maxLines = 3, shape = RoundedCornerShape(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { editing = false; revised = text }) { Text("取消") }
            Button(onClick = { host.reviseAndRetry(revised) }, enabled = revised.isNotBlank()) { Text("续写") }
        }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = discard) { Text("丢弃") }
        OutlinedButton(onClick = { editing = true }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("改一下") }
        Button(onClick = host.retry, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("重试") }
    }
}

private fun StoryIntent.hint() = when (this) {
    StoryIntent.SPEAK -> "说 · 对在场的人说话"
    StoryIntent.ACT -> "做 · 一个看得见的动作"
    StoryIntent.THINK -> "想 · 别人听不到"
    StoryIntent.DIRECT -> "导演 · 只调整走向"
    StoryIntent.PASS -> "旁观 · 让他们自己演"
}
