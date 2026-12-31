package com.companion.cc.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.designsystem.pressResponse
import com.companion.cc.ui.theme.LocalFontScale
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.TactileGesture
import com.companion.cc.ui.theme.rememberTactileAction
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun ImmersiveHomeScreen(
    onOpenModels: () -> Unit,
    onGroups: () -> Unit,
    onCompanionSelected: (String) -> Unit,
    onCustomCharacterSelected: (String) -> Unit = {},
    onNavigateToCharacterList: () -> Unit = {},
    onMessageSelected: (ChatCharacter, String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
    onStoryWorld: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val avatarOverrides by viewModel.avatarOverrides.collectAsStateWithLifecycle()
    val localModel by viewModel.isLocalModel.collectAsStateWithLifecycle(initialValue = null)
    val account = (uiState as? HomeUiState.Content)?.userId
    var query by remember(account) { mutableStateOf<String?>(null) }
    BackHandler(enabled = query != null) { query = null }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(LocalDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = LocalDateTime.now()
                delay(15 * 60_000L)
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val tint = when (now.hour) {
        in 6..10 -> colors.tertiary
        in 11..16 -> colors.primary
        in 17..19 -> colors.secondary
        else -> colors.inverseSurface
    }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint.copy(alpha = .055f), Color.Transparent)))
        .padding(top = 48.dp).wrapContentWidth().widthIn(max = 600.dp).fillMaxWidth()) {
        HomeHeader(query, onQuery = { query = it }, onNewChat = onNavigateToCharacterList, onGroups = onGroups)
        when (val state = uiState) {
            HomeUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is HomeUiState.Failure -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(state.message, color = MaterialTheme.colorScheme.error)
            }
            is HomeUiState.Content -> key(state.userId) {
                val latest = remember(state.items) { state.items.maxByOrNull { it.lastMessage?.timestamp ?: Long.MIN_VALUE } }
                var summary by remember(latest?.character?.id) { mutableStateOf<CompanionLifeSummary?>(null) }
                LaunchedEffect(latest, now) {
                    if (latest != null) summary = viewModel.today(state.userId, latest.character.id, now)
                }
                var matches by remember(query, state) { mutableStateOf<List<MessageMatch>?>(null) }
                var searchFailed by remember(query, state) { mutableStateOf(false) }
                LaunchedEffect(query, state) {
                    val text = query?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        delay(250L)
                        try {
                            matches = viewModel.search(state, text)
                        } catch (_: android.database.sqlite.SQLiteException) {
                            searchFailed = true
                        }
                    }
                }
                HomeConversations(state.items, avatarOverrides, localModel, query, onNavigateToCharacterList,
                    latest, summary, matches, searchFailed, onMessageSelected,
                    onOpenModels = onOpenModels,
                    onStoryWorld = onStoryWorld,
                    onPin = { viewModel.update(state.userId, it.character.id, pinned = !it.pinned) },
                    onMute = { viewModel.update(state.userId, it.character.id, muted = !it.muted) }
                ) { character ->
                    viewModel.markConversationRead(state.userId, character.id)
                    when (character) {
                        is ChatCharacter.Custom -> onCustomCharacterSelected(character.id)
                        is ChatCharacter.BuiltIn -> onCompanionSelected(character.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(query: String?, onQuery: (String?) -> Unit, onNewChat: () -> Unit, onGroups: () -> Unit) {
    val ink = LocalVisualTheme.current.tokens.contentPrimary
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 24.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (query == null) {
            Spacer(Modifier.size(24.dp).drawWithCache {
                val d = size.minDimension
                val ray = Path().apply {
                    moveTo(d / 2, 0f)
                    quadraticBezierTo(d * .56f, d * .44f, d, d / 2)
                    quadraticBezierTo(d * .56f, d * .56f, d / 2, d)
                    quadraticBezierTo(d * .44f, d * .56f, 0f, d / 2)
                    quadraticBezierTo(d * .44f, d * .44f, d / 2, 0f)
                    close()
                }
                onDrawBehind { drawPath(ray, ink) }
            })
            Text(
                "SYLORA", Modifier.weight(1f).padding(start = 10.dp).semantics { heading() },
                color = ink, fontSize = 14.sp, letterSpacing = if (LocalDensity.current.fontScale > 1.4f) 1.sp else 3.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            V9PMIconButton(Icons.Outlined.Search, "搜索", { onQuery("") })
            V9PMIconButton(Icons.Outlined.Groups, "群聊与故事", onGroups, iconSize = 24.dp)
            V9PMIconButton(Icons.Outlined.Add, "选择角色开始对话", onNewChat)
        } else {
            val focus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "搜索角色或聊天记录" },
                placeholder = { Text("搜索角色或聊天记录", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
            )
            V9PMIconButton(Icons.Outlined.Close, "关闭搜索", { onQuery(null) })
            LaunchedEffect(focus) { focus.requestFocus() }
        }
    }
}

@Composable
internal fun HomeConversations(
    conversations: List<HomeCharacterItem>,
    avatarOverrides: Map<String, String>,
    localModel: Boolean?,
    query: String?,
    onNewChat: () -> Unit,
    latest: HomeCharacterItem?,
    summary: CompanionLifeSummary?,
    matches: List<MessageMatch>?,
    searchFailed: Boolean,
    onMessageSelected: (ChatCharacter, String) -> Unit,
    onPin: (HomeCharacterItem) -> Unit,
    onMute: (HomeCharacterItem) -> Unit,
    onOpenModels: () -> Unit,
    onStoryWorld: (() -> Unit)? = null,
    onOpen: (ChatCharacter) -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    var onlyUnread by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val large = LocalDensity.current.fontScale * LocalFontScale.current > 1.3f
    val compact = configuration.screenWidthDp < 360 || large
    val gutter = if (compact) 16.dp else 24.dp
    val searching = query != null
    val unreadCount = conversations.count { it.hasUnreadMessage }
    // The latest conversation lives in the hero. Keep it out of the recent list so the same
    // name, snippet and timestamp are not repeated; onlyUnread and search still show every hit.
    val results = remember(conversations, query, onlyUnread, latest) {
        when {
            query != null -> conversations.homeSearchResults(query)
            onlyUnread -> conversations.filter { it.hasUnreadMessage }
            else -> conversations.filterNot { it.character.id == latest?.character?.id }
        }
    }
    // A filter or search change starts a new list, without cached read rows or the old scroll anchor.
    key(searching, onlyUnread) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 16.dp)
        ) {
            if (!searching) {
                if (onlyUnread) {
                    item(key = "unreadToggle") {
                        TextButton(onClick = { onlyUnread = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("查看全部会话")
                        }
                    }
                } else {
                    if (latest == null) {
                        item(key = "empty", contentType = "empty") {
                            HomeEmptyState(onNewChat = onNewChat)
                        }
                    } else {
                        item(key = "hero", contentType = "hero") {
                            HomeHero(
                                item = latest,
                                localModel = localModel,
                                summary = summary,
                                compact = compact,
                                onClick = { onOpen(latest.character) },
                                onPin = { onPin(latest) },
                                onMute = { onMute(latest) }
                            )
                        }
                    }
                    if (onStoryWorld != null) item(key = "storyWorld", contentType = "storyEntry") {
                        StoryWorldEntry(onOpen = onStoryWorld)
                    }
                    // Demoted local model entry: a quiet pill under the hero/empty state.
                    item(key = "localModels", contentType = "utility") {
                        Box(Modifier.fillMaxWidth().padding(top = 10.dp, start = 2.dp)) {
                            HomeModelEntry(onOpen = onOpenModels)
                        }
                    }
                    if (unreadCount > 0) {
                        item(key = "unreadToggle") {
                            TextButton(onClick = { onlyUnread = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("只看未读 · $unreadCount")
                            }
                        }
                    }
                }
            }
            val showConversationSection = searching || onlyUnread || results.isNotEmpty()
            if (showConversationSection) {
                item(key = "sectionHeader") {
                    val title = when {
                        searching -> "搜索结果"
                        onlyUnread -> "未读消息"
                        else -> "最近对话"
                    }
                    Row(
                        Modifier.padding(
                            top = if (searching) 4.dp else if (onlyUnread) 6.dp else 12.dp,
                            bottom = 8.dp
                        ).semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(title, style = MaterialTheme.typography.labelLarge, color = tokens.contentPrimary)
                        Text(
                            results.size.toString().padStart(2, '0'),
                            Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                if (results.isEmpty() && query == null) {
                    item(key = "emptyUnread") {
                        Text("没有未读消息", Modifier.padding(vertical = 20.dp), color = tokens.contentSecondary)
                    }
                }
                items(results, key = { "row:${it.character.id}" }, contentType = { "conversation" }) { entry ->
                    ChatListItem(
                        entry,
                        onClick = { onOpen(entry.character) },
                        avatarOverride = avatarOverrides[entry.character.id],
                        onPin = { onPin(entry) },
                        onMute = { onMute(entry) }
                    )
                }
            }
            if (query != null && query.isNotBlank()) {
                item(key = "matchHeader") {
                    Text(
                        when {
                            searchFailed -> "记录搜索失败，请重新搜索"
                            matches == null -> "正在搜索聊天记录…"
                            matches.isEmpty() -> "没有匹配的已读记录"
                            else -> "聊天记录 · 最近 ${matches.size} 条"
                        },
                        Modifier.padding(top = 14.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.contentSecondary
                    )
                }
                items(matches.orEmpty(), key = { "message:${it.message.id}" }, contentType = { "hit" }) { match ->
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { onMessageSelected(match.character, match.message.id) }
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            "${match.character.name} · ${formatTimestamp(match.message.timestamp)}",
                            color = tokens.contentSecondary,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(match.message.content, maxLines = 2, overflow = TextOverflow.Ellipsis, color = tokens.contentPrimary)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StoryWorldEntry(onOpen: () -> Unit) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.AutoStories, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("故事模式", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("故事世界", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("自建世界、选角参演，随时回来续写", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatListItem(
    item: HomeCharacterItem,
    onClick: () -> Unit,
    avatarOverride: String?,
    onPin: () -> Unit,
    onMute: () -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    val avatar = CharacterAvatarResolver.resolve(item.character, avatarOverride)
    var menu by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val click = rememberTactileAction(action = onClick)
    val longPress = rememberTactileAction(gesture = TactileGesture.LONG_PRESS) { menu = true }
    Row(
        Modifier.fillMaxWidth().semantics {
            role = Role.Button
            if (item.hasUnreadMessage) stateDescription = "未读"
        }.combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = click,
            onLongClickLabel = "会话操作",
            onLongClick = longPress
        ).pressResponse(interaction, tokens.backdrop.isDark, MaterialTheme.shapes.medium)
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Avatar(
            avatarUrl = avatar.avatarUrl, emoji = avatar.emoji, backgroundColor = auraColorFor(item.character.name),
            size = 52.dp, showRing = true, showOnlineRing = item.isOnline
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val stacked = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale * LocalFontScale.current > 1.4f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.pinned) Icon(Icons.Outlined.PushPin, "已置顶", Modifier.size(16.dp), tint = tokens.contentSecondary)
                if (item.muted) Icon(Icons.Outlined.NotificationsOff, "免打扰", Modifier.size(16.dp), tint = tokens.contentSecondary)
                Text(item.character.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    color = tokens.contentPrimary, maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (!stacked) item.lastMessage?.let {
                    Text(formatTimestamp(it.timestamp), style = MaterialTheme.typography.labelSmall,
                        color = tokens.contentMuted, maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.hasUnreadMessage) Spacer(Modifier.size(6.dp).background(tokens.status.info, CircleShape))
                Text(
                    text = if (item.hasUnreadMessage) "有新消息" else item.lastMessage?.content ?: "还没有消息",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.hasUnreadMessage) tokens.contentPrimary else tokens.contentSecondary,
                    fontWeight = if (item.hasUnreadMessage) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (stacked) item.lastMessage?.let {
                Text(formatTimestamp(it.timestamp), style = MaterialTheme.typography.labelSmall, color = tokens.contentMuted)
            }
        }
        Box {
            V9PMIconButton(Icons.Outlined.MoreVert, "${item.character.name}的会话选项", { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (item.pinned) "取消置顶" else "置顶会话") }, onClick = { menu = false; onPin() })
                DropdownMenuItem(text = { Text(if (item.muted) "关闭免打扰" else "开启免打扰") }, onClick = { menu = false; onMute() })
            }
        }
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val dateFormat = DateTimeFormatter.ofPattern("MM/dd", Locale.ROOT)

internal fun formatTimestamp(timestamp: Long, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
    val time = Instant.ofEpochMilli(timestamp).atZone(zone)
    return when (time.toLocalDate()) {
        today -> time.format(clockFormat)
        today.minusDays(1) -> "昨天"
        else -> time.format(dateFormat)
    }
}
