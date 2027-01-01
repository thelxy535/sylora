package com.companion.cc.ui.story

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.outlined.Search
import com.companion.cc.domain.chat.safePrefix
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.story.StoryActor
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryTemplate
import com.companion.cc.domain.story.StoryWorld
import com.companion.cc.ui.components.V9PMIconButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
                        style = MaterialTheme.typography.titleLarge, maxLines = if (world == null) 2 else 1, overflow = TextOverflow.Ellipsis)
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
                    StoryStage(world, state, remember(vm) { vm.stageHost() })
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
            Text(text, Modifier.weight(1f).heightIn(max = 92.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                color = content, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onClose) { Text("关闭", color = content) }
        }
    }
}

private fun storyTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

/** 每部故事从主题色里挑一个稳定色调，作为封面与强调色。 */
@Composable
internal fun storyAccent(world: StoryWorld): Color {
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
        state.worlds.filter { key.isEmpty() || it.title.contains(key, ignoreCase = true) || it.setting.contains(key, ignoreCase = true) }
            .sortedByDescending { it.favorite }
    }
    if (removing != null) AlertDialog(
        onDismissRequest = { remove = null }, title = { Text("删除这部故事？") },
        text = { Text("「${removing.title}」的世界、角色和剧情将从本机删除，不影响普通聊天。") },
        confirmButton = { TextButton(onClick = { remove = null; vm.deleteWorld(removing.id) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }
    )
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "hero") { StoryHero(state, vm) }
        if (state.worlds.size < StoryLimits.WORLDS) item(key = "templates") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("从模板开始 · 一步进入", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(end = 4.dp)) {
                    items(state.templates, key = { it.id }) { template -> TemplateCard(template, state.canCreate) { vm.useTemplate(template.id) } }
                }
            }
        }
        if (state.worlds.isNotEmpty()) item(key = "search") {
            OutlinedTextField(query, { query = it.safePrefix(40) }, Modifier.fillMaxWidth(),
                label = { Text("搜索故事") }, singleLine = true, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        }
        if (state.worlds.isNotEmpty()) item(key = "mine") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("我的故事 · ${state.worlds.size}/${StoryLimits.WORLDS}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (state.worlds.size >= StoryLimits.WORLDS) Text("存档已满", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (state.worlds.isNotEmpty() && shown.isEmpty()) item(key = "emptySearch") {
            Text("没有匹配的故事，试试其他故事名或世界设定。", style = MaterialTheme.typography.bodyMedium)
        }
        items(shown, key = { "world:${it.id}" }) { world ->
            WorldCard(world, busy = state.busy, onOpen = { vm.openWorld(world.id) },
                onDelete = { remove = world.id }, onFavorite = { vm.toggleFavorite(world.id) })
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun StoryHero(state: StoryWorldUi, vm: StoryWorldViewModel) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.verticalGradient(listOf(scheme.primaryContainer, scheme.secondaryContainer)))
        .padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Outlined.AutoStories, null, tint = scheme.onPrimaryContainer)
        Text("你决定演谁，故事往哪走", style = MaterialTheme.typography.headlineSmall, color = scheme.onPrimaryContainer)
        Text("不用先写设定：选个模板，或者直接开一部，写下一句话就能继续。",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer.copy(alpha = .86f))
        if (state.worlds.size < StoryLimits.WORLDS) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::begin, enabled = state.canCreate) { Text("新建故事") }
            OutlinedButton(onClick = vm::quickStart, enabled = state.canCreate) { Text("直接开写") }
        } else Text("存档已满。请先备份，再删除不需要的故事。", color = scheme.onPrimaryContainer)
        if (state.worlds.isEmpty()) {
            Text("第一步：写下你的行动 · 第二步：看世界如何回应", style = MaterialTheme.typography.labelMedium,
                color = scheme.onPrimaryContainer.copy(alpha = .72f))
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun TemplateCard(template: StoryTemplate, enabled: Boolean, onPick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(onClick = onPick, enabled = enabled, modifier = Modifier.width(172.dp).heightIn(min = 112.dp),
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
    OutlinedCard(onClick = onOpen, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(accent))
            Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(Brush.verticalGradient(listOf(accent, accent.copy(alpha = .55f)))),
                        contentAlignment = Alignment.Center) {
                        Text(world.title.substring(0, world.title.offsetByCodePoints(0, 1)),
                            style = MaterialTheme.typography.titleMedium, color = scheme.onPrimary)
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
                }
                if (world.pending != null) Badge(scheme.tertiaryContainer, scheme.onTertiaryContainer, "待续写")
                val excerpt = world.pending?.text ?: world.turns.lastOrNull()?.beats?.lastOrNull()?.text ?: world.opening.ifBlank { world.setting }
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
internal fun ExistingActorDialog(characters: List<ChatCharacter>, cast: List<StoryActor>, add: (ChatCharacter) -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text("选择已有角色") },
        text = {
            val available = characters.filter { c -> cast.none { it.sourceCharacterId == c.id } }
            if (available.isEmpty()) Text("没有其他可加入的角色。") else LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(available, key = { it.id }) { character ->
                    TextButton(modifier = Modifier.fillMaxWidth(), onClick = { add(character); close() }) { Text(character.name) }
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("关闭") } }
    )
}

@Composable
internal fun OriginalActorDialog(add: (String, String) -> Unit, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var profile by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("创作故事专属角色") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.safePrefix(StoryLimits.NAME) }, Modifier.fillMaxWidth(), label = { Text("角色名") }, singleLine = true)
            OutlinedTextField(profile, { profile = it.safePrefix(StoryLimits.ROLE) }, Modifier.fillMaxWidth(),
                label = { Text("这个角色是谁？（选填）") }, minLines = 2, maxLines = 4)
        }
    }, confirmButton = { TextButton(onClick = { add(name, profile); close() }, enabled = name.isNotBlank()) { Text("加入故事") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun WorldEditor(draft: StoryWorldDraft, state: StoryWorldUi, vm: StoryWorldViewModel) {
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var createOpen by rememberSaveable { mutableStateOf(false) }
    if (importOpen) ExistingActorDialog(state.characters, draft.cast, vm::addExisting) { importOpen = false }
    if (createOpen) OriginalActorDialog(vm::addOriginal) { createOpen = false }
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                enabled = state.canCreate && draft.title.isNotBlank() && draft.setting.isNotBlank()) {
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
