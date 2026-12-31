package com.companion.cc.ui.story

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.runtime.snapshotFlow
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
                world != null -> key(world.id) {
        val host = remember(vm, world.id) {
            StoryStageHost(
                submit = { intent, text, target -> vm.submit(intent, text, target) },
                letCharactersAct = vm::letCharactersAct, retry = vm::retry, stop = vm::stop,
                undoLastTurn = vm::undoLastTurn, rewindBefore = vm::rewindBefore, switchRole = vm::switchRole,
                discardPending = vm::discardPending, reviseAndRetry = vm::reviseAndRetry, deleteWorld = vm::deleteWorld,
                saveDetails = vm::saveDetails, transcript = vm::transcript, markExported = vm::markExported,
                consumeDraftAction = vm::consumeDraftAction, saveDirective = vm::saveDirective, addLore = vm::addLore,
                removeLore = vm::removeLore, toggleLore = vm::toggleLore, branch = vm::branchFrom,
                enterScene = vm::enterScene, exitScene = vm::exitScene, saveScene = vm::saveScene
            )
        }
        StoryStage(world, state, host)
                }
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
internal fun StoryLibrary(state: StoryWorldUi, vm: StoryWorldViewModel) {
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

internal fun ColumnScope.StoryStage(world: StoryWorld, state: StoryWorldUi, host: StoryStageHost) {
    val roles = remember(world.cast) { world.cast.associate { it.id to it.name } }
    val accent = storyAccent(world)
    val player = roles[world.playerId].orEmpty()
    val recorded = world.pending ?: world.turns.lastOrNull()?.action
    var line by rememberSaveable(world.playerId) { mutableStateOf("") }
    var intent by rememberSaveable(world.playerId) { mutableStateOf(StoryIntent.SPEAK) }
    var targetId by rememberSaveable(world.playerId) { mutableStateOf<String?>(null) }
    var seenAction by rememberSaveable { mutableStateOf(recorded?.id) }
    var sceneOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var editPending by rememberSaveable(state.world?.pending?.id) { mutableStateOf(false) }
    var revisedLine by rememberSaveable(state.world?.pending?.id) { mutableStateOf(state.world?.pending?.text.orEmpty()) }
    var deleteStory by rememberSaveable { mutableStateOf(false) }
    var undoConfirm by rememberSaveable { mutableStateOf(false) }
    var editDetails by rememberSaveable { mutableStateOf(false) }
    var directiveOpen by rememberSaveable { mutableStateOf(false) }
    var loreOpen by rememberSaveable { mutableStateOf(false) }
    var branchOpen by rememberSaveable { mutableStateOf(false) }
    var recapOpen by rememberSaveable { mutableStateOf(false) }
    var rewindId by rememberSaveable { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val pending = world.pending
    val present = world.presentActors().map { it.id }.toSet()
    val here = world.cast.filter { present.contains(it.id) }
    val count = 1 + world.turns.size + if (pending != null) 1 else 0
    val list = rememberLazyListState(initialFirstVisibleItemIndex = count - 1)
    val scope = rememberCoroutineScope()
    var lastItem by remember { mutableIntStateOf(count - 1) }
    var hasOlderContentOpen by remember(list) { mutableStateOf(false) }
    LaunchedEffect(list, count) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { last -> hasOlderContentOpen = last != null && last < count - 1 }
    }
    LaunchedEffect(recorded?.id) {
        if (recorded != null && recorded.id != seenAction && line.trim() == recorded.text) line = ""
        seenAction = recorded?.id
    }
    LaunchedEffect(state.draftAction) {
        state.draftAction?.let { text -> line = text.take(StoryLimits.ACTION); host.consumeDraftAction() }
    }
    LaunchedEffect(count) {
        val wasReadingLatest = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= lastItem - 1 } ?: true
        if (count - 1 != lastItem && wasReadingLatest && !list.isScrollInProgress) list.scrollToItem(count - 1)
        lastItem = count - 1
    }

    SceneDialog(world, roles, present, sceneOpen, { sceneOpen = false }, host)
    if (menuOpen) StoryMenuDialog(
        world = world,
        onDismiss = { menuOpen = false },
        onScene = { menuOpen = false; sceneOpen = true },
        onDetails = { menuOpen = false; editDetails = true },
        onDirective = { menuOpen = false; directiveOpen = true },
        onLore = { menuOpen = false; loreOpen = true },
        onRecap = { menuOpen = false; recapOpen = true },
        onCopy = { menuOpen = false; host.transcript()?.let { clipboard.setText(AnnotatedString(it)); host.markExported() } },
        onBranch = { menuOpen = false; branchOpen = true },
        onDelete = { menuOpen = false; deleteStory = true }
    )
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
        }, confirmButton = { TextButton(onClick = { editDetails = false; host.saveDetails(editedTitle, editedSetting, editedOpening) }, enabled = editedTitle.isNotBlank() && editedSetting.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editDetails = false }) { Text("取消") } })
    }
    if (recapOpen) {
        val recap = remember(world.turns) { world.recap() }
        AlertDialog(onDismissRequest = { recapOpen = false }, title = { Text("前情提要") }, text = {
            Text(recap.ifBlank { "还没到需要回顾的长短。" }, style = MaterialTheme.typography.bodyMedium)
        }, confirmButton = { TextButton(onClick = { recapOpen = false }) { Text("关闭") } })
    }
    if (directiveOpen) StoryDirectiveDialog(world, host.saveDirective) { directiveOpen = false }
    if (loreOpen) StoryLoreDialog(world, host.addLore, host.removeLore, host.toggleLore) { loreOpen = false }
    if (branchOpen) AlertDialog(onDismissRequest = { branchOpen = false }, title = { Text("分出新故事？") },
        text = { Text("当前进度会复制成一部独立的新故事，原来的故事保持不变。") },
        confirmButton = { TextButton(onClick = { branchOpen = false; host.branch(world.turns.lastOrNull()?.action?.id) }) { Text("分出") } },
        dismissButton = { TextButton(onClick = { branchOpen = false }) { Text("取消") } })
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("丢弃这条行动？") },
        text = { Text("这条行动将从存档移除，之前的故事不会改变。") },
        confirmButton = { TextButton(onClick = { discard = false; host.discardPending() }) { Text("丢弃") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("取消") } })
    if (deleteStory) AlertDialog(onDismissRequest = { deleteStory = false }, title = { Text("删除这部故事？") },
        text = { Text("「${world.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。") },
        confirmButton = { TextButton(onClick = { deleteStory = false; host.deleteWorld(world.id) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleteStory = false }) { Text("取消") } })
    if (undoConfirm) AlertDialog(onDismissRequest = { undoConfirm = false }, title = { Text("撤回上一回合？") },
        text = { Text("最后一段旁白会移除，你的行动回到待续写，可以重试或丢弃。") },
        confirmButton = { TextButton(onClick = { undoConfirm = false; host.undoLastTurn() }) { Text("撤回") } },
        dismissButton = { TextButton(onClick = { undoConfirm = false }) { Text("取消") } })
    val rewindTurn = world.turns.firstOrNull { it.action.id == rewindId }
    if (rewindTurn != null) {
        val index = world.turns.indexOfFirst { it.action.id == rewindId }
        val removed = world.turns.size - index
        AlertDialog(onDismissRequest = { rewindId = null }, title = { Text("从这一回重写？") },
            text = { Text("这一回及之后共 $removed 回会移除，原来的行动会留在输入框。") },
            confirmButton = { TextButton(onClick = { val id = rewindId; rewindId = null; if (id != null) host.rewindBefore(id) }) { Text("重写") } },
            dismissButton = { TextButton(onClick = { rewindId = null }) { Text("取消") } })
    }

    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(sceneLabel(world).ifBlank { "未设置场面" }, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = { sceneOpen = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("场面") }
        V9PMIconButton(Icons.Outlined.MoreVert, "更多", { menuOpen = true }, enabled = !state.busy)
    }

    val recap = remember(world.turns) { world.recap() }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "opening") { OpeningBlock(world.opening.ifBlank { "写下 $player 的第一句话，故事从这里开始。" }) }
        if (recap.isNotBlank()) item(key = "recap") {
            TextButton(onClick = { recapOpen = true }, contentPadding = PaddingValues(0.dp)) {
                Text("前情提要 · ${world.turns.size - 4} 回之前", style = MaterialTheme.typography.labelMedium)
            }
        }
        itemsIndexed(world.turns, key = { _, turn -> turn.action.id }) { index, turn ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChapterRule(index + 1)
                PlayerBlock(roles[turn.action.actorId].orEmpty(), intentLabelOf(turn.action.intent), turn.action.text, accent) {
                    if (!state.busy && pending == null) {
                        TextButton(onClick = { rewindId = turn.action.id }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("改写", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                turn.beats.forEach { beat ->
                    if (beat.actorId == null) NarratorBlock(beat.text)
                    else SpeechBlock(roles[beat.actorId].orEmpty(), beat.text)
                }
            }
        }
        pending?.let { p ->
            item(key = "pending:${p.id}") {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("待续写 · ${roles[p.actorId].orEmpty()}", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(p.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
    if (hasOlderContentOpen) {
        TextButton(onClick = { scope.launch { list.animateScrollToItem(count - 1) } }, modifier = Modifier.align(Alignment.End)) {
            Text("回到最新", style = MaterialTheme.typography.labelMedium)
        }
    }
    InputDock(
        world = world, state = state, host = host, player = player, here = here,
        intent = intent, onIntent = { intent = it }, targetId = targetId, onTarget = { targetId = it },
        line = line, onLine = { line = it }, pending = pending,
        editPending = editPending, onEditPending = { editPending = it }, revisedLine = revisedLine,
        onRevisedLine = { revisedLine = it }, onDiscard = { discard = true }, onUndo = { undoConfirm = true }
    )
}

private fun sceneLabel(world: StoryWorld): String = listOf(world.scene.location, world.scene.time, "在场 ${world.presentActors().size} 人").filter { it.isNotBlank() }.joinToString(" · ")

private fun intentLabelOf(intent: StoryIntent): String = when (intent) {
    StoryIntent.SPEAK -> "说"
    StoryIntent.ACT -> "做"
    StoryIntent.THINK -> "想"
    StoryIntent.DIRECT -> "导演"
    StoryIntent.PASS -> "旁观"
}

@Composable
private fun ColumnScope.InputDock(
    world: StoryWorld, state: StoryWorldUi, host: StoryStageHost, player: String,
    here: List<com.companion.cc.domain.story.StoryActor>,
    intent: StoryIntent, onIntent: (StoryIntent) -> Unit, targetId: String?, onTarget: (String?) -> Unit,
    line: String, onLine: (String) -> Unit, pending: StoryAction?,
    editPending: Boolean, onEditPending: (Boolean) -> Unit, revisedLine: String, onRevisedLine: (String) -> Unit,
    onDiscard: () -> Unit, onUndo: () -> Unit
) {
    var intentMenu by remember { mutableStateOf(false) }
    var targetMenu by remember { mutableStateOf(false) }
    Surface(tonalElevation = 2.dp, shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                state.busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(Modifier.weight(1f))
                    if (pending != null) TextButton(onClick = { host.stop() }) { Text("停止") }
                }
                pending != null && editPending -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(revisedLine, { onRevisedLine(it.take(StoryLimits.ACTION)) }, Modifier.fillMaxWidth(),
                        label = { Text("修改这条行动") }, maxLines = 3, shape = RoundedCornerShape(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { onEditPending(false) }) { Text("取消") }
                        Button(onClick = { host.reviseAndRetry(revisedLine) }, enabled = revisedLine.isNotBlank()) { Text("续写") }
                    }
                }
                pending != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("行动已存下", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onDiscard) { Text("丢弃") }
                    OutlinedButton(onClick = { onEditPending(true) }) { Text("改一下") }
                    Button(onClick = { host.retry() }) { Text("重试") }
                }
                world.turns.size >= StoryLimits.TURNS -> Text("这部故事已达存档上限，仍可阅读。",
                    Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                else -> {
                    if (world.suggestions.isNotEmpty()) SuggestRow(world.suggestions) { onLine(it.take(StoryLimits.ACTION)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box {
                            AssistChip(onClick = { intentMenu = true }, label = { Text(intentLabelOf(intent)) })
                            DropdownMenu(expanded = intentMenu, onDismissRequest = { intentMenu = false }) {
                                StoryIntent.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(intentHint(option)) }, onClick = { onIntent(option); intentMenu = false })
                                }
                            }
                        }
                        if (intent == StoryIntent.SPEAK && here.isNotEmpty()) {
                            Box {
                                AssistChip(onClick = { targetMenu = true }, label = {
                                    Text(here.firstOrNull { it.id == targetId }?.name ?: "对谁说")
                                })
                                DropdownMenu(expanded = targetMenu, onDismissRequest = { targetMenu = false }) {
                                    DropdownMenuItem(text = { Text("不指定") }, onClick = { onTarget(null); targetMenu = false })
                                    here.forEach { actor ->
                                        DropdownMenuItem(text = { Text(actor.name) }, onClick = { onTarget(actor.id); targetMenu = false })
                                    }
                                }
                            }
                        }
                        OutlinedTextField(line, { onLine(it.take(StoryLimits.ACTION)) }, Modifier.weight(1f),
                            placeholder = { Text("$player 要做什么？") }, maxLines = 3, shape = RoundedCornerShape(16.dp))
                        FilledIconButton(onClick = { host.submit(intent, line, targetId) }, enabled = line.isNotBlank()) {
                            Icon(Icons.Outlined.Send, "继续")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (world.turns.isNotEmpty()) TextButton(onClick = onUndo, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("撤回上一回", style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.weight(1f))
                        Text("${line.length}/${StoryLimits.ACTION}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun intentHint(intent: StoryIntent): String = when (intent) {
    StoryIntent.SPEAK -> "说 · 对在场的人说话"
    StoryIntent.ACT -> "做 · 一个看得见的动作"
    StoryIntent.THINK -> "想 · 别人听不到"
    StoryIntent.DIRECT -> "导演 · 只调整走向"
    StoryIntent.PASS -> "旁观 · 让他们自己演"
}

@Composable
private fun SuggestRow(suggestions: List<String>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        suggestions.take(2).forEach { suggestion ->
            AssistChip(onClick = { onPick(suggestion) }, label = {
                Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
            })
        }
    }
}

@Composable
private fun OpeningBlock(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.25f)
}

@Composable
private fun ChapterRule(index: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        Text("第 $index 回", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

@Composable
private fun PlayerBlock(name: String, intent: String, text: String, accent: Color, trailing: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$name · $intent", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = accent)
            trailing?.invoke()
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun NarratorBlock(text: String) {
    Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .88f), lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.3f)
}

@Composable
private fun SpeechBlock(name: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(start = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text("「$text」", style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SceneDialog(
    world: StoryWorld,
    roles: Map<String, String>,
    present: Set<String>,
    open: Boolean,
    onClose: () -> Unit,
    host: StoryStageHost
) {
    if (!open) return
    var location by remember(world.id) { mutableStateOf(world.scene.location) }
    var time by remember(world.id) { mutableStateOf(world.scene.time) }
    AlertDialog(onDismissRequest = onClose, title = { Text("场面") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                OutlinedTextField(location, { location = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("地点") }, singleLine = true)
            }
            item {
                OutlinedTextField(time, { time = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("时间") }, singleLine = true)
            }
            item { Text("在场角色", style = MaterialTheme.typography.labelLarge) }
            items(world.cast, key = { it.id }) { actor ->
                val inside = present.contains(actor.id)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(actor.name + if (actor.id == world.playerId) " · 我" else "", Modifier.weight(1f))
                    TextButton(onClick = { if (inside) host.exitScene(actor.id) else host.enterScene(actor.id) }) {
                        Text(if (inside) "退场" else "入场")
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { host.saveScene(location, time); onClose() }) { Text("保存场面") }
    }, dismissButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
private fun StoryMenuDialog(
    world: StoryWorld,
    onDismiss: () -> Unit,
    onScene: () -> Unit,
    onDetails: () -> Unit,
    onDirective: () -> Unit,
    onLore: () -> Unit,
    onRecap: () -> Unit,
    onCopy: () -> Unit,
    onBranch: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(world.title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MenuItem("场面与在场角色", onScene)
            MenuItem("世界设定", onDetails)
            MenuItem("写作设置 · ${world.directive.pov.name.lowercase()} / ${world.directive.pace.name.lowercase()}", onDirective)
            MenuItem("世界书 · ${world.lore.size} 条", onLore)
            MenuItem("前情提要", onRecap)
            MenuItem("复制全文", onCopy)
            MenuItem("分出新故事", onBranch)
            MenuItem("删除这部故事", onDelete)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
    }
}
