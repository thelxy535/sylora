package com.companion.cc.ui.story

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Place
import com.companion.cc.domain.story.StoryAction
import com.companion.cc.domain.story.StoryIntent
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryTemplate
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
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(top = 44.dp)
            .wrapContentWidth().widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                V9PMIconButton(Icons.Outlined.ArrowBack, "返回", back, enabled = !state.busy)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(if (draft != null) "新建故事" else world?.title ?: "故事模式",
                        style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (draft == null && world == null) {
                        Text("挑一个世界，或者直接开写", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            state.error?.let { Banner(it, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, vm::clearError) }
            state.notice?.let { Banner(it, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, vm::clearNotice) }
            when {
                !state.ready -> if (state.error == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
                draft != null -> WorldEditor(draft, state, vm)
                world != null -> key(world.id) { StoryStage(world, state, vm) }
                else -> StoryLibrary(state, vm)
            }
        }
    }
}

@Composable
private fun Banner(text: String, container: Color, content: Color, onClose: () -> Unit) {
    Surface(color = container, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 8.dp), color = content, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onClose) { Text("关闭", color = content) }
        }
    }
}

private fun storyTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

/** 每部故事从主题色里挑一个稳定色调，作为封面与强调色。 */
@Composable
private fun storyAccent(world: StoryWorld): Color {
    val palette = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary)
    return palette[Math.floorMod(world.id.hashCode(), palette.size)]
}

@Composable
private fun StoryLibrary(state: StoryWorldUi, vm: StoryWorldViewModel) {
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val removing = state.worlds.firstOrNull { it.id == remove }
    val shown = remember(state.worlds, query) {
        val key = query.trim()
        if (key.isEmpty()) state.worlds.sortedByDescending { it.favorite }
        else state.worlds.filter { it.title.contains(key, ignoreCase = true) || it.setting.contains(key, ignoreCase = true) }
    }
    if (removing != null) AlertDialog(
        onDismissRequest = { remove = null }, title = { Text("删除这部故事？") },
        text = { Text("「${removing.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。") },
        confirmButton = { TextButton(onClick = { remove = null; vm.deleteWorld(removing.id) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }
    )
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "hero") { StoryHero(state, vm) }
        item(key = "templates") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("从模板开始 · 一步进入", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(end = 4.dp)) {
                    items(state.templates, key = { it.id }) { template -> TemplateCard(template) { vm.useTemplate(template.id) } }
                }
            }
        }
        if (state.worlds.isNotEmpty()) item(key = "search") {
            OutlinedTextField(query, { query = it.take(40) }, Modifier.fillMaxWidth(),
                label = { Text("搜索故事") }, singleLine = true, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        }
        if (state.worlds.isNotEmpty()) item(key = "mine") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("我的故事 · ${state.worlds.size}/${StoryLimits.WORLDS}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (state.worlds.size >= StoryLimits.WORLDS) Text("存档已满", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(shown, key = { it.id }) { world ->
            WorldCard(world, busy = state.busy, onOpen = { vm.openWorld(world.id) },
                onDelete = { remove = world.id }, onFavorite = { vm.toggleFavorite(world.id) })
        }
    }
}

@Composable
private fun StoryHero(state: StoryWorldUi, vm: StoryWorldViewModel) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.secondaryContainer)))
        .padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Outlined.AutoStories, null, tint = scheme.onPrimaryContainer)
        Text("你决定演谁，故事往哪走", style = MaterialTheme.typography.headlineSmall, color = scheme.onPrimaryContainer)
        Text("不用先写设定：选个模板，或者直接开一部，写下一句话就能继续。",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer.copy(alpha = .86f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::begin, enabled = !state.busy && state.worlds.size < StoryLimits.WORLDS) { Text("新建故事") }
            if (state.worlds.size < StoryLimits.WORLDS) {
                OutlinedButton(onClick = vm::quickStart, enabled = !state.busy) { Text("直接开写") }
            }
        }
        if (state.worlds.isEmpty()) {
            Text("第一步：写下你的行动 · 第二步：看世界如何回应", style = MaterialTheme.typography.labelMedium,
                color = scheme.onPrimaryContainer.copy(alpha = .72f))
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun TemplateCard(template: StoryTemplate, onPick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(onClick = onPick, modifier = Modifier.width(172.dp).heightIn(min = 112.dp),
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(template.label, style = MaterialTheme.typography.titleSmall, color = scheme.onSurfaceVariant)
            Text(template.title, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant.copy(alpha = .8f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${template.cast.size} 位角色 · 开场已写好", style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant.copy(alpha = .7f))
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun WorldCard(world: StoryWorld, busy: Boolean, onOpen: () -> Unit, onDelete: () -> Unit, onFavorite: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val accent = storyAccent(world)
    val player = world.cast.firstOrNull { it.id == world.playerId }?.name.orEmpty()
    val progress = (world.turns.size.toFloat() / StoryLimits.TURNS).coerceIn(0f, 1f)
    OutlinedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(accent))
            Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(Brush.verticalGradient(listOf(accent, accent.copy(alpha = .55f)))),
                        contentAlignment = Alignment.Center) {
                        Text(world.title.take(1), style = MaterialTheme.typography.titleMedium, color = scheme.onPrimary)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(world.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("扮演 $player · ${world.turns.size} 回合", style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onFavorite, enabled = !busy) {
                        Icon(if (world.favorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                            if (world.favorite) "取消收藏" else "收藏",
                            tint = if (world.favorite) scheme.tertiary else scheme.onSurfaceVariant)
                    }
                    if (world.pending != null) Badge(scheme.tertiaryContainer, scheme.onTertiaryContainer, "待续写")
                }
                val excerpt = world.turns.lastOrNull()?.beats?.lastOrNull()?.text ?: world.opening.ifBlank { world.setting }
                Text(excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = accent, trackColor = accent.copy(alpha = .16f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("更新 ${storyTime(world.updatedAt)}", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant)
                    TextButton(onClick = onDelete, enabled = !busy) { Text("删除") }
                    FilledTonalButton(onClick = onOpen, enabled = !busy) {
                        Text(if (world.turns.isEmpty() && world.pending == null) "开始" else "继续")
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(container: Color, content: Color, text: String) {
    Surface(color = container, shape = RoundedCornerShape(999.dp)) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = content)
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
        AlertDialog(onDismissRequest = { createOpen = false }, title = { Text("创作故事专属角色") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(StoryLimits.NAME) }, Modifier.fillMaxWidth(), label = { Text("角色名") }, singleLine = true)
                OutlinedTextField(profile, { profile = it.take(StoryLimits.ROLE) }, Modifier.fillMaxWidth(),
                    label = { Text("这个角色是谁？（选填）") }, minLines = 2, maxLines = 4)
            }
        }, confirmButton = { TextButton(onClick = { vm.addOriginal(name, profile); createOpen = false }, enabled = name.isNotBlank()) { Text("加入故事") } },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("取消") } })
    }
    Column(Modifier.fillMaxWidth()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (draft.fromTemplate != null) item(key = "tpl") {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("已套用模板，改成你想要的样子，或者直接开始。",
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            item(key = "world") {
                StepSection(1, "世界", "一句话也够，之后随时能改") {
                    OutlinedTextField(draft.title, vm::setTitle, Modifier.fillMaxWidth(), label = { Text("故事名") },
                        enabled = !state.busy, singleLine = true)
                    OutlinedTextField(draft.setting, vm::setSetting, Modifier.fillMaxWidth(), label = { Text("世界设定") },
                        placeholder = { Text("例如：海退去后，只有在夜里才现身的浮城。") }, minLines = 3, maxLines = 6, enabled = !state.busy)
                    OutlinedTextField(draft.opening, vm::setOpening, Modifier.fillMaxWidth(), label = { Text("开场一幕（选填）") },
                        minLines = 2, maxLines = 5, enabled = !state.busy)
                }
            }
            item(key = "cast") {
                StepSection(2, "角色", "可以跳过，系统先放一个「我」") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { importOpen = true }, enabled = !state.busy && draft.cast.size < StoryLimits.CAST) { Text("选已有角色") }
                        OutlinedButton(onClick = { createOpen = true }, enabled = !state.busy && draft.cast.size < StoryLimits.CAST) { Text("创作新角色") }
                    }
                }
            }
            items(draft.cast, key = { it.id }) { actor ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(actor.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { vm.removeActor(actor.id) }, enabled = !state.busy) { Text("移除") }
                        }
                        Text(if (actor.sourceCharacterId == null) "故事专属" else "已有角色", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(draft.protagonistId == actor.id, { vm.setDraftProtagonist(actor.id) }, { Text("主角") }, enabled = !state.busy)
                            FilterChip(draft.playerId == actor.id, { vm.setDraftPlayer(actor.id) }, { Text("我来演") }, enabled = !state.busy)
                        }
                    }
                }
            }
        }
        Surface(tonalElevation = 3.dp, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
            Button(onClick = vm::saveWorld, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                enabled = !state.busy && draft.title.isNotBlank() && draft.setting.isNotBlank()) {
                Text(if (draft.cast.isEmpty()) "开始这部故事" else "保存并进入")
            }
        }
    }
}

@Composable
private fun StepSection(index: Int, title: String, hint: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center) {
                Text("$index", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary)
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ColumnScope.StoryStage(world: StoryWorld, state: StoryWorldUi, vm: StoryWorldViewModel) {
    val roles = remember(world.cast) { world.cast.associate { it.id to it.name } }
    val accent = storyAccent(world)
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
    var directiveOpen by rememberSaveable { mutableStateOf(false) }
    var loreOpen by rememberSaveable { mutableStateOf(false) }
    var branchOpen by rememberSaveable { mutableStateOf(false) }
    var intent by rememberSaveable { mutableStateOf(StoryIntent.ACT) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    var sceneOpen by rememberSaveable { mutableStateOf(false) }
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
            text = { Text("这一回合及之后的 $removed 个回合会从存档移除，原来的行动会留在输入框里。") },
            confirmButton = { TextButton(onClick = { val id = rewindId; rewindId = null; if (id != null) vm.rewindBefore(id) }) { Text("重写") } },
            dismissButton = { TextButton(onClick = { rewindId = null }) { Text("取消") } })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = accent.copy(alpha = .14f), shape = RoundedCornerShape(999.dp)) {
            Text("你扮演 $player", Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelLarge, color = accent)
        }
        Spacer(Modifier.weight(1f))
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
                DropdownMenuItem(text = { Text("写作设置") }, onClick = { menuOpen = false; directiveOpen = true })
                DropdownMenuItem(text = { Text("世界书 · ") }, onClick = { menuOpen = false; loreOpen = true })
                DropdownMenuItem(text = { Text("分出新故事") }, onClick = { menuOpen = false; branchOpen = true }, enabled = world.pending == null)
                DropdownMenuItem(text = { Text("删除这部故事") }, onClick = { menuOpen = false; deleteStory = true })
            }
        }
    }
    if (sceneOpen) {
        var place by remember(world.id) { mutableStateOf(world.scene.location) }
        var whenText by remember(world.id) { mutableStateOf(world.scene.time) }
        AlertDialog(onDismissRequest = { sceneOpen = false }, title = { Text("场面") }, text = {
            LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { OutlinedTextField(place, { place = it.take(StoryLimits.LOCATION) }, Modifier.fillMaxWidth(),
                    label = { Text("地点") }, placeholder = { Text("例如：灯塔底层") }, singleLine = true) }
                item { OutlinedTextField(whenText, { whenText = it.take(StoryLimits.TIME) }, Modifier.fillMaxWidth(),
                    label = { Text("时间") }, placeholder = { Text("例如：落潮后的第二夜") }, singleLine = true) }
                item { Text("在场角色", style = MaterialTheme.typography.labelLarge) }
                items(world.cast, key = { it.id }) { actor ->
                    val onStage = world.presentActors().any { it.id == actor.id }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(actor.name + if (actor.id == world.playerId) "（你）" else "", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium)
                        if (actor.id != world.playerId) {
                            TextButton(onClick = { if (onStage) vm.exitScene(actor.id) else vm.enterScene(actor.id) },
                                enabled = !state.busy && world.pending == null) { Text(if (onStage) "离场" else "入场") }
                        } else Text("在场", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { vm.saveScene(place, whenText); sceneOpen = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { sceneOpen = false }) { Text("取消") } })
    }
    if (directiveOpen) StoryDirectiveDialog(world, vm::saveDirective) { directiveOpen = false }
    if (loreOpen) StoryLoreDialog(world, vm::addLore, vm::removeLore, vm::toggleLore) { loreOpen = false }
    if (branchOpen) AlertDialog(onDismissRequest = { branchOpen = false }, title = { Text("分出新故事？") },
        text = { Text("当前进度会复制成一部独立的新故事，原来的故事保持不变。之后两边各写各的。") },
        confirmButton = { TextButton(onClick = { branchOpen = false; vm.branchFrom(world.turns.lastOrNull()?.action?.id) }) { Text("分出") } },
        dismissButton = { TextButton(onClick = { branchOpen = false }) { Text("取消") } })
    if (showSetting) {
        AlertDialog(onDismissRequest = { showSetting = false }, title = { Text(world.title) }, text = {
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(world.setting + "\n主角：" + roles[world.protagonistId].orEmpty()) }
                items(world.cast, key = { it.id }) { actor -> Text(actor.name + if (actor.description.isBlank()) "" else " · ${actor.description}") }
            }
        }, confirmButton = { TextButton(onClick = { showSetting = false }) { Text("关闭") } })
    }
    val recap = remember(world.turns) { world.recap() }
    SceneBar(world) { sceneOpen = true }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "opening") { OpeningCard(world.opening.ifBlank { "舞台已就绪。写下 $player 的第一句话或行动。" }, accent) }
        if (recap.isNotBlank()) item(key = "recap") { RecapCard(recap) }
        itemsIndexed(world.turns, key = { _, turn -> turn.action.id }) { index, turn ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TurnDivider(index)
                PlayerActionBlock(roles[turn.action.actorId].orEmpty(), turn.action, accent) {
                    if (!state.busy && world.pending == null) {
                        TextButton(onClick = { rewindId = turn.action.id }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("从这回合重写") }
                    }
                }
                turn.beats.forEach { beat ->
                    val speakerId = beat.actorId
                    if (speakerId == null) NarratorRow(beat.text)
                    else SpeechBubble(roles[speakerId].orEmpty(), beat.text, beatColor(speakerId, accent))
                }
            }
        }
        world.pending?.let { p ->
            item(key = "pending:${p.id}") { PendingCard("${roles[p.actorId].orEmpty()} · 待续写", p.text) }
        }
    }
    if (hasOlderContentOpen) TextButton(onClick = { scope.launch { list.scrollToItem(count - 1) } },
        modifier = Modifier.align(Alignment.End)) { Text("回到最新剧情") }
    Surface(tonalElevation = 3.dp, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (state.usingLocal) "本机模型 · 普通聊天记录不参与" else "云端模型 · 当前故事内容会发送给模型服务",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                state.busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(Modifier.weight(1f))
                    if (world.pending != null) TextButton(onClick = vm::stop) { Text("停止生成") }
                }
                pending != null && editPending -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(revisedLine, { revisedLine = it.take(StoryLimits.ACTION) }, Modifier.fillMaxWidth(),
                        label = { Text("修改待续写行动") }, maxLines = 3)
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editPending = false; revisedLine = pending.text }) { Text("取消") }
                        Button(onClick = { vm.reviseAndRetry(revisedLine) }, enabled = revisedLine.isNotBlank()) { Text("保存并续写") }
                    }
                }
                pending != null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("行动已保存，可以原样重试或修改后再续写。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::retry) { Text("重试续写") }
                        OutlinedButton(onClick = { editPending = true }) { Text("修改行动") }
                        TextButton(onClick = { discard = true }) { Text("丢弃") }
                    }
                }
                world.turns.size >= StoryLimits.TURNS -> Text("这部故事已达到存档上限，仍可阅读之前的剧情。",
                    Modifier.padding(vertical = 8.dp))
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (world.suggestions.isNotEmpty()) SuggestionRow(world.suggestions) { line = it.take(StoryLimits.ACTION) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(StoryIntent.SPEAK to "说", StoryIntent.ACT to "做", StoryIntent.THINK to "想", StoryIntent.DIRECT to "导演")
                            .forEach { (value, label) ->
                                FilterChip(intent == value, { intent = value; if (value != StoryIntent.SPEAK) targetId = null }, { Text(label) })
                            }
                        AssistChip(onClick = { vm.letCharactersAct() }, enabled = !state.busy && world.pending == null,
                            label = { Text("让他们演") })
                    }
                    if (intent == StoryIntent.SPEAK) {
                        val others = world.presentActors().filter { it.id != world.playerId }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            others.take(4).forEach { actor ->
                                FilterChip(targetId == actor.id, { targetId = if (targetId == actor.id) null else actor.id },
                                    { Text("对 ${actor.name}") })
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(line, { line = it.take(StoryLimits.ACTION) }, Modifier.weight(1f),
                            placeholder = { Text(composerHint(intent, player)) }, maxLines = 4, shape = RoundedCornerShape(20.dp))
                        FilledIconButton(onClick = { vm.submit(intent, line, targetId) }, enabled = line.isNotBlank(),
                            modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Outlined.Send, "继续故事")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (world.turns.isNotEmpty()) TextButton(onClick = { undoConfirm = true }, enabled = !state.busy) { Text("撤回上一回合") }
                        Spacer(Modifier.weight(1f))
                        Text("${line.length}/${StoryLimits.ACTION}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun OpeningCard(text: String, accent: Color) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("序", style = MaterialTheme.typography.labelLarge, color = accent)
            Text(text, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
        }
    }
}

@Composable
private fun PlayerActionCard(speaker: String, text: String, accent: Color, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(color = accent.copy(alpha = .16f), shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
            modifier = Modifier.widthIn(max = 320.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(speaker, style = MaterialTheme.typography.labelMedium, color = accent)
                Text(text, style = MaterialTheme.typography.bodyLarge)
                trailing?.invoke()
            }
        }
    }
}

@Composable
private fun NarratorRow(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium,
        fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DialogueRow(speaker: String, text: String, accent: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(3.dp).heightIn(min = 28.dp).clip(RoundedCornerShape(999.dp)).background(accent.copy(alpha = .5f)))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(speaker, style = MaterialTheme.typography.labelMedium, color = accent)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun PendingCard(speaker: String, text: String) {
    OutlinedCard(Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp,
        MaterialTheme.colorScheme.tertiary)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(speaker, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun RecapCard(recap: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("前情提要", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(recap, style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) 40 else 3, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
@Composable
private fun SceneBar(world: StoryWorld, onEdit: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val where = listOf(world.scene.location, world.scene.time).filter { it.isNotBlank() }.joinToString(" · ")
    val present = world.presentActors()
    Surface(color = scheme.surfaceVariant, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Place, null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                Text(where.ifBlank { "未写地点" }, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("在场 ${present.size}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                present.take(5).forEach { actor ->
                    Surface(color = scheme.primary.copy(alpha = .12f), shape = RoundedCornerShape(999.dp)) {
                        Text(actor.name, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                    }
                }
                if (present.size > 5) Text("+${present.size - 5}", style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TurnDivider(index: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("第 ${index + 1} 回", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

@Composable
private fun IntentBadge(intent: StoryIntent, accent: Color) {
    val label = when (intent) {
        StoryIntent.SPEAK -> "说"
        StoryIntent.ACT -> "做"
        StoryIntent.THINK -> "想"
        StoryIntent.DIRECT -> "导演"
        StoryIntent.PASS -> "旁观"
    }
    Surface(color = accent.copy(alpha = .16f), shape = RoundedCornerShape(6.dp)) {
        Text(label, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = accent)
    }
}

@Composable
private fun ActorAvatar(name: String, color: Color, size: Int = 28) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(999.dp)).background(color.copy(alpha = .18f)),
        contentAlignment = Alignment.Center) {
        Text(name.take(1), style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
private fun SpeechBubble(speaker: String, text: String, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActorAvatar(speaker, color)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(speaker, style = MaterialTheme.typography.labelMedium, color = color)
            Surface(color = color.copy(alpha = .10f), shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp)) {
                Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun PlayerActionBlock(speaker: String, action: StoryAction, accent: Color, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(color = accent.copy(alpha = .14f), shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
            modifier = Modifier.widthIn(max = 330.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IntentBadge(action.intent, accent)
                    Text(speaker, style = MaterialTheme.typography.labelMedium, color = accent)
                }
                Text(action.text, style = MaterialTheme.typography.bodyLarge)
                trailing?.invoke()
            }
        }
    }
}

private fun composerHint(intent: StoryIntent, player: String): String = when (intent) {
    StoryIntent.SPEAK -> "$player 说什么？"
    StoryIntent.ACT -> "$player 做了什么？"
    StoryIntent.THINK -> "$player 心里在想什么？（别人听不到）"
    StoryIntent.DIRECT -> "想让故事往哪走？（不算角色行动）"
    StoryIntent.PASS -> "$player 先不动，让在场的人继续"
}

/** 每个角色一个稳定色相，读的时候一眼分清谁在说。 */
@Composable
private fun beatColor(actorId: String, fallback: Color): Color {
    val scheme = MaterialTheme.colorScheme
    val palette = listOf(scheme.primary, scheme.tertiary, scheme.secondary, scheme.error.copy(alpha = .85f))
    return palette[Math.floorMod(actorId.hashCode(), palette.size)].takeIf { it != fallback } ?: scheme.primary
}