package com.companion.cc.ui.group

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.cc.domain.group.GroupLine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.components.ActionCaption
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.theme.GlassSurface

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.GroupConversation(state: GroupState, room: GroupRoom, vm: GroupViewModel, openPrivate: (ChatCharacter) -> Unit) {
    val members = remember(state.characters, room.memberIds) {
        room.memberIds.mapNotNull { id -> state.characters.find { it.id == id } }
    }
    val list = rememberLazyListState()
    var memberId by remember { mutableStateOf<String?>(null) }
    var marked by remember { mutableStateOf<GroupLine?>(null) }
    val target = members.find { it.id == state.target }
    val compact = LocalConfiguration.current.screenHeightDp < 440
    val busy = state.generating || state.saving
    val primary = MaterialTheme.colorScheme.primary
    val ime = WindowInsets.isImeVisible
    if (!ime || !compact) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(members, key = { it.id }) { person ->
                FilterChip(selected = person.id == state.target, onClick = { memberId = person.id },
                    label = { Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 156.dp)) },
                    leadingIcon = { Icon(Icons.Outlined.AlternateEmail, null, Modifier.size(16.dp)) })
            }
        }
    }
    LaunchedEffect(state.lines.lastOrNull()?.id, state.speaker) {
        if (list.firstVisibleItemIndex < 2 || state.lines.lastOrNull()?.senderId == null) list.scrollToItem(0)
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, reverseLayout = true,
        contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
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
        items(state.lines.asReversed(), key = { it.id }) { line ->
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
                    OutlinedButton(onClick = { vm.draft(example) }, enabled = state.draft.isBlank()) { Text(example) }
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
        OutlinedTextField(state.draft, draft, Modifier.weight(1f), maxLines = 4, shape = RoundedCornerShape(22.dp),
            enabled = !state.generating, placeholder = { Text("发到群里", maxLines = 1) })
        when {
            state.generating -> V9PMIconButton(Icons.Outlined.Stop, "停止回复", stop, selected = true)
            state.draft.isBlank() && state.lines.isNotEmpty() -> FilledTonalButton(onClick = resume, enabled = !state.saving,
                contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text("继续") }
            else -> V9PMIconButton(Icons.Outlined.Send, "发送群消息", send, enabled = state.draft.isNotBlank() && !state.saving, selected = state.draft.isNotBlank())
        }
    }
}
