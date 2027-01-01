package com.companion.cc.ui.group

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.world.Neighborhood
import com.companion.cc.domain.world.NeighborhoodRoutes
import com.companion.cc.domain.world.NeighborhoodSnapshot
import com.companion.cc.ui.components.ActionCaption
import com.companion.cc.ui.components.ReturnToLatest
import com.companion.cc.ui.components.followConversation
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.theme.GlassSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Duration
import java.time.LocalDateTime

/** Suggested text is optional. Recheck the live, room-scoped composer before a synchronous write. */
internal fun GroupState.suggestionHandler(current: () -> GroupState, draft: (String) -> Unit): ((String) -> Unit)? {
    val expectedRoom = room ?: return null
    val expectedOwner = owner
    fun accepts(state: GroupState) = state.ready && !state.editing && !state.saving && !state.generating &&
        state.draft.isEmpty() && state.owner == expectedOwner && state.selected == expectedRoom.id &&
        state.room?.mode == expectedRoom.mode
    if (!accepts(this)) return null
    return { text -> if (accepts(current())) draft(text) }
}

@Composable
internal fun ColumnScope.GroupConversation(state: GroupState, room: GroupRoom, vm: GroupViewModel, openPrivate: (ChatCharacter) -> Unit) {
    val members = remember(state.characters, room.memberIds) {
        room.memberIds.mapNotNull { id -> state.characters.find { it.id == id } }
    }
    var memberId by remember { mutableStateOf<String?>(null) }
    var marked by remember { mutableStateOf<GroupLine?>(null) }
    val target = members.find { it.id == state.target }
    val busy = state.generating || state.saving
    val primary = MaterialTheme.colorScheme.primary
    val suggest = state.suggestionHandler({ vm.ui.value }, vm::draft)
    GroupTimeline(state, room.mode, members, { memberId = it }, suggest = suggest) {
        if (state.generating) item("stream") {
            val speaker = members.firstOrNull { it.id == state.speaker }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.foundation.Canvas(Modifier.width(28.dp).height(30.dp)) {
                    val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                    val ink = speaker?.let { auraColorFor(it.name) } ?: primary
                    drawLine(ink.copy(alpha = .28f), androidx.compose.ui.geometry.Offset(center.x, 0f),
                        androidx.compose.ui.geometry.Offset(center.x, size.height), 1.dp.toPx())
                    drawCircle(ink, 3.dp.toPx(), center)
                }
                Column(Modifier.weight(1f)) {
                    Text((speaker?.name ?: "群成员") + " 正在接续", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    val dialogue = remember(state.partial, room.mode) {
                        if (room.mode == GroupMode.STORY) state.partial else MessageContentParser.parseStream(state.partial).dialogue
                    }
                    if (dialogue.isNotBlank()) Text(dialogue, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        items(state.lines.asReversed(), key = { "line:${it.id}" }) { line ->
            val person = members.find { it.id == line.senderId }
            GroupBubble(line, person, room.mode, !busy, { memberId = line.senderId }, { marked = line })
        }
        if (state.hasOlder) item("older") {
            TextButton(onClick = vm::older, modifier = Modifier.fillMaxWidth()) { Text("查看更早的消息") }
        }
        if (state.lines.isEmpty() && !busy) item("welcome") {
            GlassSurface(Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(when (room.mode) {
                        GroupMode.CHAT -> "说点什么，让大家接话。"
                        GroupMode.STORY -> "给出故事的第一句话。"
                        GroupMode.ROLEPLAY -> "这里是哪里？你扮演谁？"
                    }, style = MaterialTheme.typography.titleMedium)
                    Text("点角色名可以指定发言或转到私聊。群聊不会读取已有私聊。" +
                        (if (room.mode == GroupMode.CHAT) "角色刚说的日常活动可在私聊中延续，不带入未标记的群消息原文。" else "") +
                        if (state.model == null) "使用云端时，角色设定和相关群消息会发送至所选服务。" else "当前使用本机模型。",
                        style = MaterialTheme.typography.bodyMedium)
                    val example = when (room.mode) {
                        GroupMode.CHAT -> "周末一起去露营吧，你们想带什么？"
                        GroupMode.STORY -> "给我讲个睡前故事吧，从一家只在雨天出现的书店开始。"
                        GroupMode.ROLEPLAY -> "我们在停运的车站等车，我是失去记忆的旅客。远处传来了汽笛声。"
                    }
                    OutlinedButton(onClick = { suggest?.invoke(example) }, enabled = suggest != null) { Text(example) }
                }
            }
        }
    }
    if (target != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("只请 ${target.name} 回答", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { vm.target(null) }, enabled = !busy) { Icon(Icons.Outlined.Close, "取消点名") }
        }
    }
    GroupComposer(state, vm::draft, { vm.send() }, { vm.send(continueOnly = true) }, vm::stop)
    members.find { it.id == memberId }?.let { person ->
        AlertDialog(onDismissRequest = { memberId = null }, icon = { MemberAvatar(person) }, title = { Text(person.name) },
            text = {
                Column {
                    TextButton(onClick = { vm.target(person.id); memberId = null }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("@${person.name} · 只请这位回答")
                    }
                    TextButton(onClick = { memberId = null; openPrivate(person) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.generating) "停止群聊回复并私聊" else "进入私聊")
                    }
                }
            }, confirmButton = { TextButton(onClick = { memberId = null }) { Text("关闭") } })
    }
    marked?.let { line ->
        AlertDialog(onDismissRequest = { marked = null }, title = { Text(if (line.remembered) "取消记忆？" else "记住这条消息？") },
            text = { Text(when {
                line.remembered -> "停止作为长期背景引用。原消息仍保留在聊天记录中。"
                room.mode == GroupMode.CHAT -> "消息会成为共同记忆，发出时在场且仍在群的角色也能在私聊中引用。"
                else -> "只在本群延续剧情，不进入日常私聊。"
            }) }, confirmButton = { TextButton(onClick = { marked = null; vm.remember(line) }) {
                Text(if (line.remembered) "停止引用" else "确认记住")
            } }, dismissButton = { TextButton(onClick = { marked = null }) { Text("返回") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.GroupTimeline(
    state: GroupState,
    mode: GroupMode,
    members: List<ChatCharacter>,
    select: (String) -> Unit,
    now: () -> LocalDateTime = { LocalDateTime.now() },
    suggest: ((String) -> Unit)? = null,
    messages: LazyListScope.() -> Unit,
) {
    val list = key(state.owner, state.selected) { rememberLazyListState() }
    val latest = state.lines.lastOrNull()
    val history = list.followConversation(latest?.id, latest != null && latest.senderId == null,
        if (state.generating) state.speaker ?: "stream" else null)
    val compact = LocalConfiguration.current.screenHeightDp < 440
    // Measure the composer and target controls first, even with the board expanded and the IME up.
    Column(Modifier.weight(1f)) {
        if (!WindowInsets.isImeVisible || !compact) {
            key(state.owner, state.selected) {
                GroupHeader(mode, members, state.target, select, now, suggest)
            }
        }
        if (history && latest != null) ReturnToLatest(list)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true,
            contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            content = messages)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupHeader(
    mode: GroupMode,
    members: List<ChatCharacter>,
    target: String?,
    select: (String) -> Unit,
    now: () -> LocalDateTime,
    suggest: ((String) -> Unit)?,
) {
    var expanded by remember(mode) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(members, key = { it.id }) { person ->
                FilterChip(selected = person.id == target, onClick = { select(person.id) },
                    label = { Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 156.dp)) },
                    leadingIcon = { Icon(Icons.Outlined.AlternateEmail, null, Modifier.size(16.dp)) })
            }
        }
        if (mode == GroupMode.CHAT) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp).semantics {
                stateDescription = if (expanded) "已展开" else "已收起"
            }) {
                Text("街区公告", maxLines = 1)
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
            }
        }
    }
    if (mode == GroupMode.CHAT && expanded) {
        NeighborhoodNotice(now, suggest)
    }
}

@Composable
private fun NeighborhoodNotice(now: () -> LocalDateTime, suggest: ((String) -> Unit)?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentTime by rememberUpdatedState(now)
    var refresh by remember { mutableIntStateOf(0) }
    var notice by remember(lifecycle, refresh) { mutableStateOf<NeighborhoodSnapshot?>(null) }
    LaunchedEffect(lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (isActive) {
                    val time = currentTime()
                    val snapshot = Neighborhood.at(time)
                    notice = snapshot
                    // Wake at the next phase, or sooner to catch manual time and time-zone changes.
                    delay(Duration.between(time, snapshot.nextChange).toMillis().coerceIn(1L, 60_000L))
                }
            } finally {
                notice = null
            }
        }
    }
    notice?.let { board ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            GlassSurface(Modifier.fillMaxWidth().heightIn(max = maxHeight * .45f), useStrongFill = true) {
                key(board.nextChange) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("虚拟${board.place} · 公告不代表有人到场", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(board.headline, style = MaterialTheme.typography.titleMedium)
                        Text(board.detail, style = MaterialTheme.typography.bodyMedium)
                        Text("只填入空的输入框，不会自动发送", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(enabled = suggest != null, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            if (lifecycle.currentState == Lifecycle.State.RESUMED && notice == board) {
                                // Never turn a stale invitation tap into a different activity or discussion.
                                if (Neighborhood.at(currentTime()) == board) suggest?.invoke(board.draftText())
                                else refresh++
                            }
                        }) {
                            Text(if (board.phase == Neighborhood.Phase.CLOSED) "聊聊这场活动" else "拟一条邀请")
                        }
                        NeighborhoodMap()
                    }
                }
            }
        }
    }
}

@Composable
private fun NeighborhoodMap() {
    var expanded by remember { mutableStateOf(false) }
    MapDisclosure("街区地图", expanded) { expanded = !expanded }
    if (!expanded) return

    val places = NeighborhoodRoutes.places
    var selected by remember { mutableIntStateOf(-1) }
    MapCaption("栖桥街区 · 顺时针步行环线，点选一站查看详情")
    places.forEachIndexed { index, place ->
        val open = selected == index
        MapDisclosure(place.name, open) { selected = if (open) -1 else index }
        if (open) {
            val next = places[(index + 1) % places.size]
            val previous = places[(index + places.lastIndex) % places.size]
            MapCaption("地标：${place.landmark}")
            Text("顺时针到${next.name}，步行约 ${place.clockwiseMinutes} 分钟", style = MaterialTheme.typography.bodyMedium)
            Text("逆时针到${previous.name}，步行约 ${previous.clockwiseMinutes} 分钟", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun MapDisclosure(label: String, expanded: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
        stateDescription = if (expanded) "已展开" else "已收起"
    }) {
        Text(label, Modifier.weight(1f))
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MapCaption(text: String) {
    // A disclosure can be the last visible row in the bounded notice. Reveal its first line.
    val requester = remember { BringIntoViewRequester() }
    Text(text, Modifier.bringIntoViewRequester(requester), style = MaterialTheme.typography.bodyMedium)
    LaunchedEffect(Unit) { requester.bringIntoView() }
}

private fun NeighborhoodSnapshot.draftText(): String = "$schedule。" + when (phase) {
    Neighborhood.Phase.PREVIEW -> "等活动开始了，有人想一起去看看吗？"
    Neighborhood.Phase.OPEN -> "活动正在进行，有人想现在一起去看看吗？"
    Neighborhood.Phase.CLOSED -> "这场活动已经结束了，看到这个主题，你们会想到什么？"
}

@Composable
internal fun GroupBubble(line: GroupLine, person: ChatCharacter?, mode: GroupMode, enabled: Boolean, open: () -> Unit, mark: () -> Unit) {
    val mine = line.senderId == null
    val parsed = remember(mine, mode, line.text) {
        if (mine || mode == GroupMode.STORY) null else MessageContentParser.parse(line.text)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (person != null) Box(Modifier.size(48.dp).clickable(role = Role.Button, onClickLabel = "与${person.name}私聊或点名", onClick = open),
            contentAlignment = Alignment.Center) { MemberAvatar(person) }
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.senderName, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = mark, enabled = enabled) {
                    if (line.remembered) Icon(Icons.Outlined.Bookmark, "取消记忆", tint = MaterialTheme.colorScheme.primary)
                    else Icon(Icons.Outlined.BookmarkBorder, "记住消息", Modifier.size(18.dp))
                }
            }
            GlassSurface(shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                fillOverride = if (mine) MaterialTheme.colorScheme.primaryContainer else null,
                borderOverride = if (person != null && !mine) auraColorFor(person.name).copy(alpha = .42f) else null,
                enableBackdropBlur = false) {
                Text(parsed?.dialogue ?: line.text, color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            }
            parsed?.action?.let {
                Spacer(Modifier.height(4.dp))
                ActionCaption(it)
            }
        }
    }
}

@Composable
internal fun GroupComposer(state: GroupState, draft: (String) -> Unit, send: () -> Unit, resume: () -> Unit, stop: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val density = LocalDensity.current
        val maxLines = if (WindowInsets.ime.getBottom(density) > 0 || density.fontScale > 1.3f) 2 else 4
        OutlinedTextField(state.draft, draft, Modifier.weight(1f), maxLines = maxLines, shape = RoundedCornerShape(22.dp),
            enabled = !state.generating, placeholder = { Text("发到群里", maxLines = 1) })
        when {
            state.generating -> V9PMIconButton(Icons.Outlined.Stop, "停止回复", stop, selected = true)
            state.draft.isBlank() && state.lines.isNotEmpty() -> FilledTonalButton(onClick = resume, enabled = !state.saving,
                contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text("继续") }
            else -> V9PMIconButton(Icons.Outlined.Send, "发送群消息", send, enabled = state.draft.isNotBlank() && !state.saving, selected = state.draft.isNotBlank())
        }
    }
}
