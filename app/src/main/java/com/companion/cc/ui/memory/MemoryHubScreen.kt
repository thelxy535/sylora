package com.companion.cc.ui.memory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.ArrowOutward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.invalidationTrackerFlow
import androidx.sqlite.db.SimpleSQLiteQuery
import com.companion.cc.data.local.dao.CURRENT_EVIDENCE
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@HiltViewModel
internal class MemoryScopeViewModel @Inject constructor(
    private val database: AppDatabase, private val repository: MemoryRepository, users: CurrentUserProvider
) : ViewModel() {
    val account = users.userId

    // Opening the hub must not load proposal text or restore deferred reviews.
    fun pendingCount(userId: String, characterId: String) = database.invalidationTrackerFlow(
        "memory_reviews", "memory_sources", "messages"
    ).map { repository.countPending(MemoryScopeKey.forCharacter(userId, characterId)) }
        .catch { if (it is android.database.SQLException) emit(0) else throw it }

    // Graph and trace snapshots can outlive a branch switch. Reuse the retrieval policy,
    // checking only the ids about to be displayed, never loading archived message bodies.
    fun visibleNodes(userId: String, characterId: String, ids: List<String>, query: String? = null) = database.invalidationTrackerFlow(
        "messages", "memory_nodes", "memory_evidence", "memory_sources"
    ).map {
        // A turn may join several user messages with newlines. Never quote an archived turn,
        // even when it did not retrieve any memories.
        if (!query.isNullOrBlank() && database.query(SimpleSQLiteQuery("""
            SELECT 1 FROM messages old WHERE old.user_id = ? AND old.companion_id = ? AND old.role = 'user'
              AND old.origin GLOB 'branch:*' AND old.content != ''
              AND instr(char(10) || ? || char(10), char(10) || old.content || char(10)) > 0
              AND NOT EXISTS (SELECT 1 FROM messages live WHERE live.user_id = old.user_id
                AND live.companion_id = old.companion_id AND live.role = 'user' AND live.origin = 'chat'
                AND live.content = old.content) LIMIT 1
        """, arrayOf(userId, characterId, query))).use { it.moveToFirst() }) return@map Visibility.Hidden
        if (ids.isEmpty()) return@map Visibility.Current(emptySet())
        val scope = MemoryScopeKey.forCharacter(userId, characterId)
        val sql = "SELECT n.id FROM memory_nodes n WHERE n.scopeKey = ? AND n.status = 'active' " +
            "AND n.id IN (${ids.joinToString(",") { "?" }}) AND $CURRENT_EVIDENCE"
        database.query(SimpleSQLiteQuery(sql, arrayOf(scope, *ids.toTypedArray()))).use { rows ->
            Visibility.Current(buildSet { while (rows.moveToNext()) add(rows.getString(0)) })
        }
    }.catch { if (it is android.database.SQLException) emit(Visibility.Error) else throw it }.flowOn(Dispatchers.IO)

    sealed interface Visibility {
        data class Current(val ids: Set<String>) : Visibility
        data object Hidden : Visibility
        data object Error : Visibility
    }
}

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
    val hub by viewModel.state.collectAsStateWithLifecycle()
    val overrides by viewModel.avatarOverrides.collectAsStateWithLifecycle(initialValue = emptyMap())
    val state = hub
    val character = state?.selected
    val tokens = LocalVisualTheme.current.tokens
    Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
        if (state == null || character == null) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                MemoryHeader { }
                if (state == null) MemoryStoryCards(null, null)
                else Text("还没有可查看的角色", color = tokens.contentSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        } else key(state.userId, character.id) {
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
                        MemoryLink("记忆树", Icons.Outlined.AccountTree) { onOpenTree(character.id) }
                    }
                }
            } else Column(Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(scroll).padding(bottom = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    MemoryHeader {
                        CharacterPicker(state.characters, character, overrides) {
                            viewModel.selectCharacter(state.userId, it)
                        }
                    }
                    if (state.failed) StoryFailure(viewModel::retry)
                    val inbox = hiltViewModel<MemoryScopeViewModel>()
                    val pending by remember(inbox) { inbox.pendingCount(state.userId, character.id) }
                        .collectAsStateWithLifecycle(initialValue = 0)
                    MemoryStoryMenu(state.story, pending, openReview, openFavorites) { page = it }
                }
                if (!state.failed && state.stars.isNotEmpty()) {
                    var focusedId by remember { mutableStateOf<String?>(null) }
                    val focused = state.stars.firstOrNull { it.id == focusedId } ?: state.stars.first()
                    val openSummary = { onOpenDetail(character.id, focused.id) }
                    MemoryOrbit(state.stars, focused, state.count, openSummary, openLibrary, openReview, openFavorites) {
                        focusedId = it
                    }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                        MemorySummary(focused, openSummary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryHeader(picker: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("记忆", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
            color = LocalVisualTheme.current.tokens.contentPrimary, fontWeight = FontWeight.Normal)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { picker() }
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
private fun MemorySummary(node: MemoryNodeEntity, onClick: () -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val caption = "已确认   ·   ${Instant.ofEpochMilli(node.updatedAt).atZone(ZoneId.systemDefault()).format(memoryDate)}"
    val summary = node.content.ifBlank { node.title }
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
