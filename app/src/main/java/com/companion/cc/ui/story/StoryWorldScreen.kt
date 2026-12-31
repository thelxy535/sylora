package com.companion.cc.ui.story

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryWorld
import com.companion.cc.ui.components.V9PMIconButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun StoryWorldScreen(onBack: () -> Unit, vm: StoryWorldViewModel = hiltViewModel()) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val world = state.world
    val draft = state.draft
    val back: () -> Unit = {
        when {
            state.busy -> Unit
            draft != null -> vm.closeEditor()
            world != null -> vm.openWorld(null)
            else -> onBack()
        }
    }
    BackHandler(onBack = back)
    key(state.visit) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(top = 48.dp)
            .wrapContentWidth().widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                V9PMIconButton(Icons.Outlined.ArrowBack, "返回", back, enabled = !state.busy)
                Text(if (draft != null) "创建故事世界" else world?.title ?: "故事世界",
                    Modifier.weight(1f).padding(horizontal = 10.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2)
            }
            state.error?.let { error ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(error, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = vm::clearError) { Text("关闭") }
                    }
                }
            }
            state.notice?.let { message ->
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f).padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSecondaryContainer)
                        TextButton(onClick = vm::clearNotice) { Text("知道了") }
                    }
                }
            }
            when {
                !state.ready -> if (state.error == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
                draft != null -> WorldEditor(draft, state, vm)
                world != null -> key(world.id) { StoryStage(world, state, vm) }
                else -> WorldLibrary(state, vm)
            }
        }
    }
}

private fun formatStoryTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

@Composable
private fun WorldLibrary(state: StoryWorldUi, vm: StoryWorldViewModel) {
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    val removing = state.worlds.firstOrNull { it.id == remove }
    if (removing != null) AlertDialog(
        onDismissRequest = { remove = null }, title = { Text("删除这部故事？") },
        text = { Text("「${removing.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。") },
        confirmButton = { TextButton(onClick = { remove = null; vm.deleteWorld(removing.id) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }
    )
    LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.worlds.isEmpty()) item(key = "intro") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.AutoStories, null, tint = MaterialTheme.colorScheme.primary)
                    Text("走进你写的世界", style = MaterialTheme.typography.headlineSmall)
                    Text("把熟悉的角色带进新的世界，也可以为这部故事创造新角色。你决定自己演谁，AI 推进故事的另一边。")
                    Button(onClick = vm::begin, enabled = !state.busy && state.worlds.size < StoryLimits.WORLDS) { Text("创建故事") }
                }
            }
        }
        if (state.worlds.isNotEmpty()) item(key = "libraryHeader") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("我的故事 · ${state.worlds.size}/${StoryLimits.WORLDS}", style = MaterialTheme.typography.titleMedium)
                if (state.worlds.size >= StoryLimits.WORLDS) Text("存档已满，删除一部后可新建。")
                else Button(onClick = vm::begin, enabled = !state.busy) { Text("创建故事") }
            }
        }
        items(state.worlds, key = { it.id }) { world ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val player = world.cast.firstOrNull { it.id == world.playerId }?.name.orEmpty()
                    Text(world.title, style = MaterialTheme.typography.titleMedium)
                    Text("扮演 $player · ${world.turns.size} 回合" + if (world.pending != null) " · 有行动待续写" else "",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("登场：" + world.cast.joinToString("、") { it.name }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val excerpt = world.turns.lastOrNull()?.beats?.lastOrNull()?.text
                        ?: world.opening.ifBlank { world.setting }
                    Text(excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("最近更新 ${formatStoryTime(world.updatedAt)}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { vm.openWorld(world.id) }, enabled = !state.busy) {
                            Text(if (world.turns.isEmpty() && world.pending == null) "进入故事" else "继续上次剧情")
                        }
                        TextButton(onClick = { remove = world.id }, enabled = !state.busy) { Text("删除") }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun WorldEditor(draft: StoryWorldDraft, state: StoryWorldUi, vm: StoryWorldViewModel) {
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var createOpen by rememberSaveable { mutableStateOf(false) }
    if (importOpen) AlertDialog(
        onDismissRequest = { importOpen = false }, title = { Text("选择已有角色") },
        text = {
            val available = state.characters.filter { c -> draft.cast.none { it.sourceCharacterId == c.id } }
            if (available.isEmpty()) Text("没有其他可加入的角色。") else LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(available, key = { it.id }) { character ->
                    TextButton(modifier = Modifier.fillMaxWidth(), onClick = { vm.addExisting(character); importOpen = false }) { Text(character.name) }
                }
            }
        }, confirmButton = { TextButton(onClick = { importOpen = false }) { Text("关闭") } }
    )
    if (createOpen) {
        var name by rememberSaveable { mutableStateOf("") }
        var profile by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { createOpen = false }, title = { Text("创建故事专属角色") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(StoryLimits.NAME) }, Modifier.fillMaxWidth(), label = { Text("角色名") }, singleLine = true)
                OutlinedTextField(profile, { profile = it.take(StoryLimits.ROLE) }, Modifier.fillMaxWidth(),
                    label = { Text("这个角色是谁？（选填）") }, minLines = 2, maxLines = 4)
            }
        }, confirmButton = { TextButton(onClick = { vm.addOriginal(name, profile); createOpen = false }, enabled = name.isNotBlank()) { Text("加入故事") } },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("取消") } })
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(draft.title, vm::setTitle, Modifier.fillMaxWidth(), label = { Text("故事名") }, enabled = !state.busy, singleLine = true)
                OutlinedTextField(draft.setting, vm::setSetting, Modifier.fillMaxWidth(), label = { Text("世界设定") },
                    placeholder = { Text("例如：海退去后，只有在夜里才现身的浮城。") }, minLines = 3, maxLines = 5, enabled = !state.busy)
                OutlinedTextField(draft.opening, vm::setOpening, Modifier.fillMaxWidth(), label = { Text("开场一幕（选填）") }, minLines = 2, maxLines = 5, enabled = !state.busy)
                Text("登场角色 · ${draft.cast.size}/${StoryLimits.CAST}", style = MaterialTheme.typography.titleMedium)
                Text("主角是故事的中心，不一定由你来演。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = { importOpen = true }, enabled = !state.busy && draft.cast.size < StoryLimits.CAST) { Text("选已有角色") }
                    TextButton(onClick = { createOpen = true }, enabled = !state.busy && draft.cast.size < StoryLimits.CAST) { Text("创作新角色") }
                }
            }
        }
        items(draft.cast, key = { it.id }) { actor ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(actor.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { vm.removeActor(actor.id) }, enabled = !state.busy) { Text("移除") }
                    }
                    Text(if (actor.sourceCharacterId == null) "故事专属" else "已有角色", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(draft.protagonistId == actor.id, { vm.setDraftProtagonist(actor.id) }, { Text("主角") }, enabled = !state.busy)
                        FilterChip(draft.playerId == actor.id, { vm.setDraftPlayer(actor.id) }, { Text("我来演") }, enabled = !state.busy)
                    }
                }
            }
        }
        item {
            Button(onClick = vm::saveWorld, modifier = Modifier.fillMaxWidth(), enabled = !state.busy &&
                draft.title.isNotBlank() && draft.setting.isNotBlank() && draft.cast.isNotEmpty()) { Text("保存并进入") }
        }
    }
}

@Composable
private fun ColumnScope.StoryStage(world: StoryWorld, state: StoryWorldUi, vm: StoryWorldViewModel) {
    val roles = remember(world.cast) { world.cast.associate { it.id to it.name } }
    val player = roles[world.playerId].orEmpty()
    val recorded = world.pending ?: world.turns.lastOrNull()?.action
    var line by rememberSaveable(world.playerId) { mutableStateOf("") }
    var seenAction by rememberSaveable { mutableStateOf(recorded?.id) }
    var changeRole by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var showSetting by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var editDetails by rememberSaveable { mutableStateOf(false) }
    var deleteStory by rememberSaveable { mutableStateOf(false) }
    var undoConfirm by rememberSaveable { mutableStateOf(false) }
    var rewindId by rememberSaveable { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val pending = world.pending
    var editPending by rememberSaveable(pending?.id) { mutableStateOf(false) }
    var revisedLine by rememberSaveable(pending?.id) { mutableStateOf(pending?.text.orEmpty()) }
    val count = 1 + world.turns.size + if (world.pending != null) 1 else 0
    val list = rememberLazyListState(initialFirstVisibleItemIndex = count - 1)
    val scope = rememberCoroutineScope()
    var lastItem by remember { mutableIntStateOf(count - 1) }
    val hasOlderContentOpen by remember(list, count) {
        derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it < count - 1 } == true }
    }
    LaunchedEffect(recorded?.id) {
        if (recorded != null && recorded.id != seenAction && line.trim() == recorded.text) line = ""
        seenAction = recorded?.id
    }
    LaunchedEffect(state.draftAction) {
        state.draftAction?.let { text ->
            line = text.take(StoryLimits.ACTION)
            vm.consumeDraftAction()
        }
    }
    LaunchedEffect(count) {
        val wasReadingLatest = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= lastItem - 1 } ?: true
        if (count - 1 != lastItem && wasReadingLatest && !list.isScrollInProgress) list.scrollToItem(count - 1)
        lastItem = count - 1
    }
    if (changeRole) AlertDialog(onDismissRequest = { changeRole = false }, title = { Text("切换我扮演的角色") }, text = {
        LazyColumn(Modifier.heightIn(max = 300.dp)) {
            items(world.cast, key = { it.id }) { actor ->
                TextButton(modifier = Modifier.fillMaxWidth(), enabled = actor.id != world.playerId,
                    onClick = { changeRole = false; vm.switchRole(actor.id) }) {
                    Text(actor.name + (if (actor.id == world.protagonistId) " · 主角" else "") + (if (actor.id == world.playerId) " · 当前扮演" else ""))
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { changeRole = false }) { Text("关闭") } })
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("丢弃待续写行动？") },
        text = { Text("这条行动将从存档移除，之前的故事不会改变。") },
        confirmButton = { TextButton(onClick = { discard = false; vm.discardPending() }) { Text("丢弃") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("取消") } })
    if (editDetails) {
        var editedTitle by remember(world.id) { mutableStateOf(world.title) }
        var editedSetting by remember(world.id) { mutableStateOf(world.setting) }
        var editedOpening by remember(world.id) { mutableStateOf(world.opening) }
        AlertDialog(onDismissRequest = { editDetails = false }, title = { Text("编辑世界设定") }, text = {
            LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { OutlinedTextField(editedTitle, { editedTitle = it.take(StoryLimits.TITLE) }, Modifier.fillMaxWidth(), label = { Text("故事名") }, singleLine = true) }
                item { OutlinedTextField(editedSetting, { editedSetting = it.take(StoryLimits.SETTING) }, Modifier.fillMaxWidth(), label = { Text("世界设定") }, minLines = 3, maxLines = 6) }
                item { OutlinedTextField(editedOpening, { editedOpening = it.take(StoryLimits.OPENING) }, Modifier.fillMaxWidth(), label = { Text("开场一幕") }, minLines = 2, maxLines = 5) }
            }
        }, confirmButton = { TextButton(onClick = { editDetails = false; vm.saveDetails(editedTitle, editedSetting, editedOpening) }, enabled = editedTitle.isNotBlank() && editedSetting.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editDetails = false }) { Text("取消") } })
    }
    if (deleteStory) AlertDialog(onDismissRequest = { deleteStory = false }, title = { Text("删除这部故事？") },
        text = { Text("「${world.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。") },
        confirmButton = { TextButton(onClick = { deleteStory = false; vm.deleteWorld(world.id) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleteStory = false }) { Text("取消") } })
    if (undoConfirm) AlertDialog(onDismissRequest = { undoConfirm = false }, title = { Text("撤回上一回合？") },
        text = { Text("最后一段旁白会从存档移除，你的行动回到待续写，可以原样重试、修改或丢弃。") },
        confirmButton = { TextButton(onClick = { undoConfirm = false; vm.undoLastTurn() }) { Text("撤回") } },
        dismissButton = { TextButton(onClick = { undoConfirm = false }) { Text("取消") } })
    val rewindTurn = world.turns.firstOrNull { it.action.id == rewindId }
    if (rewindTurn != null) {
        val index = world.turns.indexOfFirst { it.action.id == rewindId }
        val removed = world.turns.size - index
        AlertDialog(onDismissRequest = { rewindId = null }, title = { Text("从这一回合重写？") },
            text = { Text("这一回合及之后的 $removed 个回合会从存档移除，原来的行动会留在输入框里，可以修改后再续写。") },
            confirmButton = { TextButton(onClick = { val id = rewindId; rewindId = null; if (id != null) vm.rewindBefore(id) }) { Text("重写") } },
            dismissButton = { TextButton(onClick = { rewindId = null }) { Text("取消") } })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("你扮演 $player", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = { changeRole = true }, enabled = !state.busy && world.pending == null && world.cast.size > 1) { Text("换角色") }
        Box {
            V9PMIconButton(Icons.Outlined.MoreVert, "更多", { menuOpen = true }, enabled = !state.busy)
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("世界设定") }, onClick = { menuOpen = false; showSetting = true })
                DropdownMenuItem(text = { Text("编辑设定") }, onClick = { menuOpen = false; editDetails = true }, enabled = world.pending == null)
                DropdownMenuItem(text = { Text("复制全文") }, onClick = {
                    menuOpen = false
                    vm.transcript()?.let { text -> clipboard.setText(AnnotatedString(text)); vm.markExported() }
                })
                DropdownMenuItem(text = { Text("删除这部故事") }, onClick = { menuOpen = false; deleteStory = true })
            }
        }
    }
    if (showSetting) {
        AlertDialog(onDismissRequest = { showSetting = false }, title = { Text(world.title) }, text = {
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(world.setting + "\n主角：" + roles[world.protagonistId].orEmpty()) }
                items(world.cast, key = { it.id }) { actor -> Text(actor.name + if (actor.description.isBlank()) "" else " · ${actor.description}") }
            }
        }, confirmButton = { TextButton(onClick = { showSetting = false }) { Text("关闭") } })
    }
    Text(if (state.usingLocal) "本机模型 · 不使用普通聊天记录" else "云端模型 · 当前故事内容会发送给模型服务",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "opening") { BeatCard("开场", world.opening.ifBlank { "舞台已就绪。写下 $player 的第一句话或行动，让故事开始。" }) }
        items(world.turns, key = { it.action.id }) { turn ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BeatCard("${roles[turn.action.actorId].orEmpty()} · 玩家行动", turn.action.text) {
                    if (!state.busy && world.pending == null) {
                        TextButton(onClick = { rewindId = turn.action.id },
                            modifier = Modifier.align(Alignment.End), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("从这回合重写") }
                    }
                }
                turn.beats.forEach { BeatCard(it.actorId?.let(roles::get) ?: "旁白", it.text) }
            }
        }
        world.pending?.let { pending -> item(key = "pending:${pending.id}") { BeatCard("${roles[pending.actorId].orEmpty()} · 待续写", pending.text) } }
    }
    if (hasOlderContentOpen) TextButton(onClick = { scope.launch { list.scrollToItem(count - 1) } },
        modifier = Modifier.align(Alignment.End)) { Text("回到最新剧情") }
    when {
        state.busy -> Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(Modifier.weight(1f))
            if (world.pending != null) TextButton(onClick = vm::stop) { Text("停止生成") }
        }
        pending != null && editPending -> Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(revisedLine, { revisedLine = it.take(StoryLimits.ACTION) }, Modifier.fillMaxWidth(),
                label = { Text("修改待续写行动") }, maxLines = 3)
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editPending = false; revisedLine = pending.text }) { Text("取消") }
                Button(onClick = { vm.reviseAndRetry(revisedLine) }, enabled = revisedLine.isNotBlank()) { Text("保存并续写") }
            }
        }
        pending != null -> Column(Modifier.padding(bottom = 8.dp)) {
            Text("行动已保存，可原样重试或修改后再续写。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { discard = true }) { Text("丢弃行动") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::retry) { Text("重试续写") }
                OutlinedButton(onClick = { editPending = true }) { Text("修改行动") }
            }
        }
        world.turns.size >= StoryLimits.TURNS -> Text("这部故事已达到存档上限，仍可阅读之前的剧情。", Modifier.padding(vertical = 10.dp))
        else -> Column(Modifier.padding(bottom = 8.dp)) {
            OutlinedTextField(line, { line = it.take(StoryLimits.ACTION) }, Modifier.fillMaxWidth(), label = { Text("$player 的台词或行动") }, maxLines = 4)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (world.turns.isNotEmpty()) TextButton(onClick = { undoConfirm = true }, enabled = !state.busy) { Text("撤回上一回合") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { vm.submit(line) }, enabled = line.isNotBlank()) { Text("继续故事") }
            }
        }
    }
}

@Composable
private fun BeatCard(speaker: String, text: String, trailing: (@Composable () -> Unit)? = null) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(speaker, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            Text(text, style = MaterialTheme.typography.bodyLarge)
            trailing?.invoke()
        }
    }
}
