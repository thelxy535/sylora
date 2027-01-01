package com.companion.cc.ui.story

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.story.*
import com.companion.cc.ui.components.V9PMIconButton
import kotlinx.coroutines.launch

@Composable
internal fun ColumnScope.StoryStage(world: StoryWorld, state: StoryWorldUi, host: StoryStageHost) {
    val roles = remember(world.cast) { world.cast.associate { it.id to it.name } }
    val player = roles.getValue(world.playerId)
    val pending = world.pending
    val editable = !state.busy && pending == null
    var dialog by rememberSaveable { mutableStateOf<StoryDialog?>(null) }
    var turnId by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    fun show(next: StoryDialog?, actionId: String? = null) {
        focus.clearFocus()
        turnId = actionId
        dialog = next
    }
    dialog?.let { StoryDialogs(it, turnId, world, state, host) { next -> show(next) } }

    val largeText = LocalDensity.current.fontScale > 1.2f
    val scene = remember(world.scene, world.cast) {
        listOf(world.scene.location, world.scene.time, "在场 ${world.presentActors().size} 人")
            .filter { it.isNotBlank() }.joinToString(" · ")
    }
    val source = if (state.usingLocal) "本机续写" else "云端续写"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("我演 · $player", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (largeText) source else scene, style = MaterialTheme.typography.labelMedium,
                color = if (largeText) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!largeText) Text(source, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp))
        TextButton(onClick = { show(StoryDialog.SCENE) }, enabled = editable, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("场面") }
        V9PMIconButton(Icons.Outlined.MoreVert, "更多", { show(StoryDialog.MENU) }, enabled = !state.busy)
    }

    if (largeText) Text(scene, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    val accent = storyAccent(world)
    val lastChapter = world.turns.size + if (pending == null) 0 else 1
    val list = rememberLazyListState(initialFirstVisibleItemIndex = lastChapter)
    val scope = rememberCoroutineScope()
    // Follow a newly staged action. Its reply uses the same key and opens at the start of the
    // chapter, unless the reader has scrolled away. The end marker also handles oversized turns.
    val currentId = pending?.id ?: world.turns.lastOrNull()?.action?.id
    var previous by remember { mutableStateOf(currentId) }
    LaunchedEffect(currentId, pending != null, lastChapter) {
        if (currentId != previous && !list.isScrollInProgress) list.scrollToItem(lastChapter)
        previous = currentId
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), state = list, contentPadding = PaddingValues(bottom = 8.dp)) {
            item(key = "opening") {
                Column {
                    Text(world.opening.ifBlank { world.setting }, style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.25f)
                    if (world.turns.size > StoryLimits.RECENT) TextButton(onClick = { show(StoryDialog.RECAP) }) {
                        Text("前情提要 · 前 ${world.turns.size - StoryLimits.RECENT} 回")
                    }
                }
            }
            itemsIndexed(world.turns, key = { _, turn -> "turn:${turn.action.id}" }) { index, turn ->
                Chapter(index + 1, turn, roles, accent, editable, state.canCreate,
                    rewrite = { show(StoryDialog.REWRITE, turn.action.id) }, branch = { show(StoryDialog.BRANCH, turn.action.id) })
            }
            if (pending != null) item(key = "turn:${pending.id}") {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("待续写 · ${pending.caption(roles)}", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(pending.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(1.dp)) }
        }
        if (list.canScrollForward) FilledTonalButton(onClick = { scope.launch { list.scrollToItem(lastChapter + 1) } },
            modifier = Modifier.align(Alignment.BottomEnd).heightIn(min = 48.dp)) { Text("回到最新") }
    }
    val drafts = rememberSaveableStateHolder()
    drafts.SaveableStateProvider(world.playerId) {
        StoryComposer(world, state, host, player, onDiscard = { show(StoryDialog.DISCARD) }, onUndo = { show(StoryDialog.UNDO) })
    }
}

private fun StoryAction.caption(roles: Map<String, String>): String {
    val label = targetId?.let { "对${roles.getValue(it)}说" } ?: intent.label
    return "${roles.getValue(actorId)} · $label"
}

@Composable
private fun Chapter(index: Int, turn: StoryTurn, roles: Map<String, String>, accent: Color, editable: Boolean,
    canBranch: Boolean, rewrite: () -> Unit, branch: () -> Unit) {
    Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
            Text("第 $index 回", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        }
        turn.scene?.let { scene ->
            val where = listOf(scene.location, scene.time).filter { it.isNotBlank() }.joinToString(" · ")
            if (where.isNotEmpty()) Text(where, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(turn.action.caption(roles), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = accent)
            if (editable) {
                if (canBranch) TextButton(onClick = branch, modifier = Modifier.semantics { contentDescription = "从第 $index 回分支" },
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text("分支") }
                TextButton(onClick = rewrite, modifier = Modifier.semantics { contentDescription = "改写第 $index 回" },
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text("改写") }
            }
        }
        Text(turn.action.text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        turn.beats.forEach { beat ->
            if (beat.actorId == null) Text(beat.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .88f), lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.3f)
            else Column(Modifier.fillMaxWidth().padding(start = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(roles.getValue(beat.actorId), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text("「${beat.text}」", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
