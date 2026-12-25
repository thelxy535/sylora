package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun MemoryHubScreen(
    onOpenMemory: (String) -> Unit,
    onOpenTree: (String) -> Unit,
    onOpenReview: (String) -> Unit,
    onOpenFavorites: (String) -> Unit,
    onOpenDetail: (String, String) -> Unit,
    onOpenMessage: (ChatCharacter, String) -> Unit,
    viewModel: MemoryHubViewModel = hiltViewModel()
) {
    val hub by viewModel.state.collectAsStateWithLifecycle(initialValue = null)
    val overrides by viewModel.avatarOverrides.collectAsStateWithLifecycle(initialValue = emptyMap())
    val state = hub
    val character = state?.selected
    val tokens = LocalVisualTheme.current.tokens
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
        if (state == null || character == null) {
            Text(if (state == null) "正在读取角色…" else "还没有可查看的角色",
                Modifier.padding(24.dp), color = tokens.contentSecondary, style = MaterialTheme.typography.bodyMedium)
            return@Box
        }
        key(state.userId, character.id) {
            var page by rememberSaveable { mutableStateOf<StorySection?>(null) }
            val scroll = rememberScrollState()
            val openLibrary = { onOpenMemory(character.id) }
            val openReview = { onOpenReview(character.id) }
            val openFavorites = { onOpenFavorites(character.id) }
            val activePage = page
            if (activePage != null) {
                var life by remember { mutableStateOf<CompanionLifeSummary?>(null) }
                if (activePage == StorySection.CHARACTER && state.story != null) {
                    LaunchedEffect(character, state.story.today) {
                        life = viewModel.characterLife(state.userId, character.id)
                    }
                }
                MemoryStoryPage(activePage, character, state.story, state.failed, life,
                    back = { page = null }, retry = viewModel::retry,
                    detail = { onOpenDetail(character.id, it) }, original = { onOpenMessage(character, it) }) {
                    Column {
                        MemoryCaptureControl(character.id)
                        MemoryLink("记忆库", Icons.Outlined.MenuBook, state.count, openLibrary)
                        MemoryLink("记忆收件箱", Icons.Outlined.Inbox, onClick = openReview)
                        MemoryLink("收藏", Icons.Outlined.BookmarkBorder, onClick = openFavorites)
                        MemoryLink("记忆树", Icons.Outlined.AccountTree) { onOpenTree(character.id) }
                    }
                }
            } else Column(Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("记忆", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                            color = tokens.contentPrimary, fontWeight = FontWeight.Normal)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            CharacterPicker(state.characters, character, overrides) {
                                viewModel.selectCharacter(state.userId, it)
                            }
                        }
                    }
                    if (state.failed) StoryFailure(viewModel::retry)
                    MemoryStoryMenu(state.story) { page = it }
                    MemoryLink("记忆收件箱", Icons.Outlined.Inbox, onClick = openReview)
                }
                if (state.failed) return@Column
                var focusedId by remember { mutableStateOf<String?>(null) }
                val focused = state.stars.firstOrNull { it.id == focusedId } ?: state.stars.firstOrNull()
                val openSummary = when {
                    focused != null -> ({ onOpenDetail(character.id, focused.id) })
                    state.count == 0 -> openReview
                    else -> openLibrary
                }
                MemoryOrbit(state.stars, focused, state.count, openSummary, openLibrary, openReview, openFavorites) {
                    focusedId = it
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    MemorySummary(focused, state.count, openSummary)
                }
            }
        }
    }
}

@Composable
private fun CharacterPicker(
    characters: List<ChatCharacter>, current: ChatCharacter, overrides: Map<String, String>, onSelect: (String) -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    var expanded by remember { mutableStateOf(false) }
    val canSwitch = characters.size > 1
    Box {
        Row(
            Modifier.heightIn(min = 48.dp).tactileClickable(enabled = canSwitch, role = Role.Button) { expanded = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            HubAvatar(current, overrides)
            Text(current.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = tokens.contentPrimary)
            if (canSwitch) Icon(Icons.Outlined.KeyboardArrowDown, "切换角色", Modifier.size(16.dp), tokens.contentSecondary)
        }
        DropdownMenu(expanded = expanded && canSwitch, onDismissRequest = { expanded = false }) {
            characters.forEach { character ->
                val active = current.id == character.id
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = active },
                    text = { Text(character.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { HubAvatar(character, overrides) },
                    trailingIcon = { if (active) Icon(Icons.Outlined.Check, null) },
                    onClick = { expanded = false; onSelect(character.id) }
                )
            }
        }
    }
}

@Composable
private fun HubAvatar(character: ChatCharacter, overrides: Map<String, String>) {
    val avatar = CharacterAvatarResolver.resolve(character, overrides[character.id])
    Avatar(avatar.avatarUrl, avatar.emoji, size = 36.dp, showRing = true, backgroundColor = auraColorFor(character.name))
}

private val memoryDate = DateTimeFormatter.ofPattern("M 月 d 日")

@Composable
private fun MemorySummary(node: MemoryNodeEntity?, count: Int?, onClick: () -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val caption = when {
        node != null -> "已确认   ·   ${Instant.ofEpochMilli(node.updatedAt).atZone(ZoneId.systemDefault()).format(memoryDate)}"
        count == null -> "记忆库"
        count == 0 -> "记忆收件箱"
        else -> "已确认   ·   $count 条"
    }
    val summary = when {
        node != null -> node.content.ifBlank { node.title }
        count == null -> "正在读取记忆…"
        count == 0 -> "留下第一条记忆，点亮星轨。"
        else -> "前往记忆库查看"
    }
    Divider(color = tokens.contentPrimary.copy(alpha = 0.12f), thickness = 0.5.dp)
    Column(Modifier.fillMaxWidth().tactileClickable(role = Role.Button, onClick = onClick).padding(vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(caption, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = tokens.contentSecondary)
            Icon(Icons.Outlined.ArrowOutward, null, Modifier.size(16.dp), tokens.contentSecondary)
        }
        Spacer(Modifier.height(10.dp))
        Text(summary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal,
            color = tokens.contentPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun MemoryLink(title: String, icon: ImageVector, count: Int? = null, onClick: () -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    Divider(color = tokens.contentPrimary.copy(alpha = 0.09f), thickness = 0.5.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).tactileClickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tokens.contentPrimary)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = tokens.contentPrimary)
        if (count != null) Text(count.toString(), style = MaterialTheme.typography.bodySmall, color = tokens.contentSecondary)
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tokens.contentSecondary)
    }
}
