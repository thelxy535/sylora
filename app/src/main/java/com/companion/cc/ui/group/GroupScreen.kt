package com.companion.cc.ui.group

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupRoom
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme

internal val GroupMode.label get() = when (this) {
    GroupMode.CHAT -> "日常群聊"
    GroupMode.STORY -> "故事接龙"
    GroupMode.ROLEPLAY -> "角色扮演"
}

private val GroupMode.symbol get() = when (this) {
    GroupMode.CHAT -> Icons.Outlined.Groups
    GroupMode.STORY -> Icons.Outlined.AutoStories
    GroupMode.ROLEPLAY -> Icons.Outlined.TheaterComedy
}

@Composable
internal fun GroupScreen(onBack: () -> Unit, onPrivate: (ChatCharacter) -> Unit, vm: GroupViewModel = hiltViewModel()) {
    val state = vm.ui.collectAsStateWithLifecycle().value
    val room = state.room
    val back: () -> Unit = {
        when {
            state.saving -> Unit
            state.editing -> vm.edit(false)
            room != null -> vm.select(null)
            else -> onBack()
        }
    }
    BackHandler(onBack = back)
    key(state.owner, state.selected) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(top = 48.dp)
            .wrapContentWidth().widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                V9PMIconButton(Icons.Outlined.ArrowBack, "返回", back, enabled = !state.saving)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    val title = when {
                        state.editing -> if (room == null) "新建群聊" else "编辑群聊"
                        else -> room?.name ?: "群聊与故事"
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (room != null && !state.editing) {
                        val backend = if (state.model == null) "云端" else "本机"
                        Text("${room.mode.label} · ${room.memberIds.size} 位角色 · $backend", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!state.editing && state.ready) {
                    if (room == null) V9PMIconButton(Icons.Outlined.GroupAdd, "创建群聊", { vm.edit(true) })
                    else V9PMIconButton(Icons.Outlined.ManageAccounts, "编辑群聊", { vm.edit(true) }, enabled = !state.generating && !state.saving)
                }
            }
            state.error?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    if (state.ready) IconButton(onClick = vm::clearError) { Icon(Icons.Outlined.Close, "关闭提示") }
                }
            }
            when {
                !state.ready -> if (state.error == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                state.editing -> GroupEditor(room, state.characters, state.saving, vm::save, vm::delete) { enabled ->
                    if (room != null) vm.setAutonomous(state.owner, room.id, enabled)
                }
                room == null -> RoomList(state.rooms, state.characters, vm::select) { vm.edit(true) }
                else -> GroupConversation(state, room, vm) { member -> vm.stop(); onPrivate(member) }
            }
        }
    }
}

@Composable
private fun RoomList(rooms: List<GroupRoom>, characters: List<ChatCharacter>, open: (String) -> Unit, create: () -> Unit) {
    val names = remember(characters) { characters.associate { it.id to it.name } }
    val night = LocalVisualTheme.current.tokens.backdrop.isDark
    LazyColumn(contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rooms.isEmpty()) item {
            GlassSurface(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(Icons.Outlined.Forum, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("把熟悉的角色聚在一起", style = MaterialTheme.typography.headlineSmall)
                    Text("选两位或更多角色，聊聊今天的事，接着讲一个故事，或一起走进你设定的场景。")
                    Button(onClick = create) { Text("选择角色建群") }
                }
            }
        }
        items(rooms, key = { it.id }) { room ->
            GlassSurface(Modifier.fillMaxWidth().pressableV5({ open(room.id) }, isNight = night),
                contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(room.mode.symbol, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(room.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(room.mode.label + " · " + room.memberIds.joinToString("、") { names[it] ?: "已离开" },
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.ChevronRight, null)
                }
            }
        }
    }
}

@Composable
internal fun MemberAvatar(person: ChatCharacter) {
    val avatar = CharacterAvatarResolver.resolve(person)
    Avatar(avatar.avatarUrl, avatar.emoji, size = 40.dp, backgroundColor = auraColorFor(person.name), showRing = true)
}

@Composable
internal fun GroupEditor(room: GroupRoom?, characters: List<ChatCharacter>, saving: Boolean,
    save: (String, List<String>, GroupMode) -> Unit, delete: () -> Unit, setAutonomous: ((Boolean) -> Unit)? = null) {
    var title by rememberSaveable { mutableStateOf(room?.name.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(room?.mode ?: GroupMode.CHAT) }
    var chosen by rememberSaveable { mutableStateOf(room?.memberIds.orEmpty().toList()) }
    val selected = chosen.filter { id -> characters.any { it.id == id } }
    var confirming by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(title, { if (it.codePointCount(0, it.length) <= 40) title = it }, Modifier.fillMaxWidth(), singleLine = true,
                enabled = !saving, label = { Text("群名称") }, placeholder = { Text("例如：深夜便利店") })
        }
        if (room == null) items(GroupMode.entries, key = { it.name }) { option ->
            Row(Modifier.fillMaxWidth().selectable(mode == option, enabled = !saving, role = Role.RadioButton,
                onClick = { mode = option }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(option.symbol, null, tint = MaterialTheme.colorScheme.primary)
                Text(option.label, Modifier.weight(1f))
                RadioButton(mode == option, onClick = null)
            }
        }
        item {
            Text(when (mode) {
                GroupMode.CHAT -> "每轮最多两位接话。标记的共同记忆也可在成员私聊中引用。"
                GroupMode.STORY -> "每轮一位角色讲述，可以随时接棒。故事记忆只留在这里。"
                GroupMode.ROLEPLAY -> "用第一条消息设定场景，角色各自行动。剧情记忆只留在这里。"
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (room?.mode == GroupMode.CHAT && setAutonomous != null) item(key = "autonomous") {
            AutonomousSetting(room.autonomous, saving, setAutonomous)
        }
        item {
            Text("群成员  ${selected.size} / 8", Modifier.padding(top = 18.dp), fontWeight = FontWeight.SemiBold)
            Text("至少选择两位。新加入的角色看不到之前的消息。", style = MaterialTheme.typography.bodySmall)
        }
        items(characters, key = { "member:${it.id}" }) { person ->
            val checked = person.id in selected
            Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, enabled = !saving && (checked || selected.size < 8)) {
                chosen = if (it) selected + person.id else selected - person.id
            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MemberAvatar(person)
                Column(Modifier.weight(1f)) {
                    Text(person.name, style = MaterialTheme.typography.titleMedium)
                    if (person.description.isNotBlank()) Text(person.description, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Checkbox(checked, onCheckedChange = null, enabled = checked || selected.size < 8)
            }
        }
        item {
            Button(onClick = { save(title.trim(), selected, mode) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !saving && title.isNotBlank() && selected.size in 2..8) { Text(if (room == null) "开始群聊" else "保存修改") }
            if (room != null) TextButton(onClick = { confirming = true }, Modifier.fillMaxWidth(), enabled = !saving) {
                Text("解散群聊", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false }, title = { Text("解散群聊？") },
        text = { Text("本群消息与共同记忆将被删除。已有私聊记录不受影响。") },
        confirmButton = { TextButton(onClick = { confirming = false; delete() }) { Text("确认解散") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } })
}

@Composable
private fun AutonomousSetting(enabled: Boolean, saving: Boolean, setAutonomous: (Boolean) -> Unit) {
    var confirming by remember(enabled) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().toggleable(enabled, enabled = !saving, role = Role.Switch) { requested ->
        if (requested) confirming = true else setAutonomous(false)
    }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("角色自主交流", style = MaterialTheme.typography.titleMedium)
            Text(if (enabled) "本群每天最多 2 条。关闭立即生效，不再保存新的自主消息。"
                else "默认关闭。群里安静时，角色可以在后台偶尔聊几句。",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null, enabled = !saving)
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("开启本群的自主交流？") },
        text = {
            Text("群里安静时，角色可以在后台偶尔聊天，本群每天最多 2 条。\n\n" +
                "角色使用当前模型。使用云端时，相关群消息和角色设定会发送给模型服务商，可能消耗额度。\n\n" +
                "开启后立即生效，无需另存。随时可以在这里关闭，关闭后不再保存新的自主消息。",
                Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(enabled = !saving, onClick = { confirming = false; setAutonomous(true) }) { Text("开启") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } }
    )
}
