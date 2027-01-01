package com.companion.cc.ui.story

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.chat.safePrefix
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryScene
import com.companion.cc.domain.story.StoryWorld

internal enum class StoryDialog { MENU, ROLE, EXISTING, ORIGINAL, SCENE, DETAILS, DIRECTIVE, LORE, RECAP, BRANCH, DISCARD, DELETE, UNDO, REWRITE }

@Composable
internal fun StoryDialogs(dialog: StoryDialog, turnId: String?, world: StoryWorld, state: StoryWorldUi,
    host: StoryStageHost, show: (StoryDialog?) -> Unit) {
    val close = { show(null) }
    val mutable = world.pending == null && !state.busy
    when (dialog) {
        StoryDialog.MENU -> {
            val clipboard = LocalClipboardManager.current
            AlertDialog(onDismissRequest = close, title = { Text(world.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (world.pending != null) Text("先处理待续写的行动，再换角、调整场面或分支。", style = MaterialTheme.typography.bodySmall)
                    MenuItem("切换我扮演的角色", mutable) { show(StoryDialog.ROLE) }
                    MenuItem("场面与在场角色", mutable) { show(StoryDialog.SCENE) }
                    MenuItem("世界设定", mutable) { show(StoryDialog.DETAILS) }
                    MenuItem("写作设置 · ${world.directive.pov.label} / ${world.directive.pace.label}") { show(StoryDialog.DIRECTIVE) }
                    MenuItem("世界书 · ${world.lore.size} 条") { show(StoryDialog.LORE) }
                    MenuItem("前情提要") { show(StoryDialog.RECAP) }
                    MenuItem("复制全文") {
                        host.transcript()?.let { clipboard.setText(AnnotatedString(it)); host.markExported() }
                        close()
                    }
                    MenuItem(if (state.worlds.size >= StoryLimits.WORLDS) "分出新故事 · 存档已满" else "分出新故事", mutable && state.canCreate) {
                        show(StoryDialog.BRANCH)
                    }
                    MenuItem("删除这部故事") { show(StoryDialog.DELETE) }
                }
            }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
        }
        StoryDialog.ROLE -> AlertDialog(onDismissRequest = close, title = { Text("我来扮演") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("换角不会改变主角。离场角色请先在「场面」中入场。", style = MaterialTheme.typography.bodySmall)
                for (actor in world.cast) {
                    val note = buildString {
                        if (actor.id == world.protagonistId) append(" · 主角")
                        if (actor.id == world.playerId) append(" · 我")
                        if (!world.isPresent(actor.id)) append(" · 已离场")
                    }
                    MenuItem(actor.name + note, mutable && world.maySpeak(actor.id)) { host.switchRole(actor.id); close() }
                }
                if (world.cast.size < StoryLimits.CAST) {
                    Divider()
                    MenuItem("选已有角色入场", mutable) { show(StoryDialog.EXISTING) }
                    MenuItem("创作新角色入场", mutable) { show(StoryDialog.ORIGINAL) }
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
        StoryDialog.EXISTING -> ExistingActorDialog(state.characters, world.cast, host.addExisting, close)
        StoryDialog.ORIGINAL -> OriginalActorDialog(host.addOriginal, close)
        StoryDialog.SCENE -> SceneDialog(world, host.saveScene, close)
        StoryDialog.DETAILS -> DetailsDialog(world, host, close)
        StoryDialog.DIRECTIVE -> StoryDirectiveDialog(world, host.saveDirective, close)
        StoryDialog.LORE -> StoryLoreDialog(world, state.busy, host.addLore, host.removeLore, host.toggleLore, close)
        StoryDialog.RECAP -> {
            val recap = remember(world.turns, world.opening, world.setting) { world.recap() }
            AlertDialog(onDismissRequest = close, title = { Text("前情提要") }, text = {
                Text(recap.ifBlank { "超过 ${StoryLimits.RECENT} 回后，这里会回顾更早的剧情。" },
                    Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium)
            }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
        }
        StoryDialog.BRANCH -> {
            val point = if (turnId == null) "当前进度" else "第 ${world.turns.indexOfFirst { it.action.id == turnId } + 1} 回及之前的剧情"
            Confirm("分出新故事？", "$point 会复制成一部独立的新故事，原故事保持不变。", "分出", close) { host.branch(turnId) }
        }
        StoryDialog.DISCARD -> Confirm("丢弃这条行动？", "这条行动将从存档移除，之前的剧情不变。", "丢弃", close, host.discardPending)
        StoryDialog.DELETE -> Confirm("删除这部故事？", "「${world.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。", "删除", close) { host.deleteWorld(world.id) }
        StoryDialog.UNDO -> Confirm("撤回上一回合？", "恢复当时的角色和场面，移除续写。原行动可修改、重试或丢弃。", "撤回", close, host.undoLastTurn)
        StoryDialog.REWRITE -> {
            val index = world.turns.indexOfFirst { it.action.id == turnId }
            Confirm("从这一回重写？", "第 ${index + 1} 回及之后共 ${world.turns.size - index} 回会移除，原行动将替换当时角色的草稿。若要保留原剧情，可先分支。",
                "重写", close) { host.rewindBefore(requireNotNull(turnId)) }
        }
    }
}

@Composable
private fun SceneDialog(world: StoryWorld, save: (StoryScene) -> Unit, close: () -> Unit) {
    var location by rememberSaveable { mutableStateOf(world.scene.location) }
    var time by rememberSaveable { mutableStateOf(world.scene.time) }
    var present by rememberSaveable { mutableStateOf(world.presentActors().map { it.id }) }
    AlertDialog(onDismissRequest = close, title = { Text("场面") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(location, { location = it.safePrefix(StoryLimits.LOCATION) }, Modifier.fillMaxWidth(), label = { Text("地点") }, singleLine = true)
            OutlinedTextField(time, { time = it.safePrefix(StoryLimits.TIME) }, Modifier.fillMaxWidth(), label = { Text("时间") }, singleLine = true)
            Text("在场角色", style = MaterialTheme.typography.labelLarge)
            for (actor in world.cast) {
                val inside = actor.id in present
                val player = actor.id == world.playerId
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(actor.name + if (player) " · 我" else "", Modifier.weight(1f))
                    TextButton(onClick = { present = if (inside) present - actor.id else present + actor.id }, enabled = !player) {
                        Text(if (player) "在场" else if (inside) "退场" else "入场")
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { save(StoryScene(location, time, present)); close() }) { Text("保存场面") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
private fun DetailsDialog(world: StoryWorld, host: StoryStageHost, close: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(world.title) }
    var setting by rememberSaveable { mutableStateOf(world.setting) }
    var opening by rememberSaveable { mutableStateOf(world.opening) }
    AlertDialog(onDismissRequest = close, title = { Text("编辑世界设定") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it.safePrefix(StoryLimits.TITLE) }, Modifier.fillMaxWidth(), label = { Text("故事名") }, singleLine = true)
            OutlinedTextField(setting, { setting = it.safePrefix(StoryLimits.SETTING) }, Modifier.fillMaxWidth(), label = { Text("世界设定") }, minLines = 3, maxLines = 6)
            OutlinedTextField(opening, { opening = it.safePrefix(StoryLimits.OPENING) }, Modifier.fillMaxWidth(), label = { Text("开场一幕") }, minLines = 2, maxLines = 5)
        }
    }, confirmButton = { TextButton(onClick = { host.saveDetails(title, setting, opening); close() }, enabled = title.isNotBlank() && setting.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
private fun Confirm(title: String, message: String, button: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { close(); confirm() }) { Text(button) } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
private fun MenuItem(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
    }
}
