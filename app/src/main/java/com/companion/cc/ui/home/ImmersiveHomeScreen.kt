package com.companion.cc.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import com.companion.cc.ui.components.V9PMIconButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.Mood
import com.companion.cc.ui.chat.components.label
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.auraColorFor
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalFontScale
import com.companion.cc.ui.theme.LocalVisualTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun ImmersiveHomeScreen(
    onCompanionSelected: (String) -> Unit,
    onCustomCharacterSelected: (String) -> Unit = {},
    onNavigateToCharacterList: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val avatarOverrides by viewModel.avatarOverrides.collectAsStateWithLifecycle()
    val localModel by viewModel.isLocalModel.collectAsStateWithLifecycle(initialValue = null)
    var query by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = query != null) { query = null }

    Column(Modifier.fillMaxSize().padding(top = 48.dp).wrapContentWidth().widthIn(max = 600.dp).fillMaxWidth()) {
        HomeHeader(query, onQuery = { query = it }, onNewChat = onNavigateToCharacterList)
        when (val state = uiState) {
            HomeUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is HomeUiState.Failure -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(state.message, color = MaterialTheme.colorScheme.error)
            }
            is HomeUiState.Content -> {
                val ids = remember(state.items) { state.items.mapTo(mutableSetOf()) { it.character.id } }
                LaunchedEffect(ids) {
                    delay(800)
                    viewModel.prewarmMessageCaches(state.items)
                }
                HomeConversations(state.items, avatarOverrides, localModel, query, onNavigateToCharacterList) { character ->
                    viewModel.markConversationRead(character.id)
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
private fun HomeHeader(query: String?, onQuery: (String?) -> Unit, onNewChat: () -> Unit) {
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
            V9PMIconButton(Icons.Outlined.Search, "搜索", { onQuery("") }, size = 40.dp)
            V9PMIconButton(Icons.Outlined.Add, "选择角色开始对话", onNewChat, size = 40.dp, iconSize = 22.dp)
        } else {
            val focus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "搜索角色或最近消息" },
                placeholder = { Text("搜索角色或最近消息", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
            )
            V9PMIconButton(Icons.Outlined.Close, "关闭搜索", { onQuery(null) }, size = 40.dp)
            LaunchedEffect(focus) { focus.requestFocus() }
        }
    }
}

@Composable
private fun HomeConversations(
    conversations: List<HomeCharacterItem>,
    avatarOverrides: Map<String, String>,
    localModel: Boolean?,
    query: String?,
    onNewChat: () -> Unit,
    onOpen: (ChatCharacter) -> Unit
) {
    val tokens = LocalVisualTheme.current.tokens
    val results = remember(conversations, query) { conversations.homeSearchResults(query) }
    val latest = conversations.firstOrNull()
    val configuration = LocalConfiguration.current
    val large = LocalDensity.current.fontScale * LocalFontScale.current > 1.3f
    val compact = configuration.screenWidthDp < 360 || large
    val space = (configuration.screenHeightDp.dp * (if (large) .12f else .20f)).coerceIn(40.dp, 152.dp)
    val gutter = if (compact) 16.dp else 24.dp
    key(query != null) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = gutter, end = gutter, bottom = 16.dp)
        ) {
            if (latest == null) {
                item {
                    Spacer(Modifier.height(space))
                    Text("和 TA 开始对话吧", style = MaterialTheme.typography.headlineMedium, color = tokens.contentPrimary)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onNewChat, modifier = Modifier.heightIn(min = 48.dp)) { Text("开始聊天") }
                }
            } else {
                if (query == null) {
                    item { ContinueChat(latest, localModel, compact, space) { onOpen(latest.character) } }
                }
                item {
                    Row(
                        Modifier.padding(top = 24.dp, bottom = 10.dp).semantics(mergeDescendants = true) { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(if (query == null) "最近消息" else "搜索结果", style = MaterialTheme.typography.labelLarge, color = tokens.contentPrimary)
                        Text(results.size.toString().padStart(2, '0'), Modifier.background(MaterialTheme.colorScheme.primaryContainer,
                            CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (results.isEmpty()) {
                    item { Text("没有找到匹配的角色或消息", Modifier.padding(vertical = 20.dp), color = tokens.contentSecondary) }
                }
                items(results, key = { it.character.id }) { entry ->
                    ChatListItem(entry, onClick = { onOpen(entry.character) }, avatarOverride = avatarOverrides[entry.character.id])
                }
            }
        }
    }
}

@Composable
private fun ContinueChat(item: HomeCharacterItem, localModel: Boolean?, compact: Boolean,
    space: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val heroStyle = if (compact) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displayLarge
    val message = item.lastMessage
    val action = if (message == null) "开始对话" else "继续对话"
    val mood = message?.takeIf { it.role == MessageRole.ASSISTANT && !item.hasUnreadMessage }?.emotion
        ?.let { name -> Mood.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.label() }
    val status = mood ?: if (item.isOnline) "在线" else "离线"
    Text(
        "01   /   $action", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelSmall,
        letterSpacing = 1.2.sp, color = tokens.contentPrimary
    )
    // The root backdrop owns the light ribbon. Keep this part of the scrollable hero clear.
    Spacer(Modifier.height(space))
    Row(
        Modifier.fillMaxWidth().semantics { role = Role.Button; contentDescription = "$action，${item.character.name}" }
            .pressableV5(onClick, isNight = tokens.backdrop.isDark),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                item.character.name, color = tokens.contentPrimary, style = heroStyle,
                fontWeight = FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Spacer(Modifier.size(6.dp).background(if (item.isOnline) tokens.status.info else tokens.contentMuted, CircleShape))
                Text(
                    when (localModel) {
                        true -> "$status   ·   本机对话"
                        false -> "$status   ·   API 对话"
                        null -> status
                    },
                    style = MaterialTheme.typography.bodySmall, color = tokens.contentPrimary
                )
            }
        }
        GlassSurface(Modifier.size(52.dp), shape = CircleShape, fillOverride = MaterialTheme.colorScheme.primaryContainer,
            enableBackdropBlur = false) {
            Icon(Icons.Outlined.NorthEast, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxSize().padding(15.dp))
        }
    }
    Spacer(Modifier.height(if (compact) 20.dp else 32.dp))
    Divider(color = tokens.contentPrimary.copy(alpha = .12f), thickness = .5.dp)
}

@Composable
fun ChatListItem(
    item: HomeCharacterItem,
    onClick: () -> Unit,
    avatarOverride: String? = null
) {
    val tokens = LocalVisualTheme.current.tokens
    val avatar = CharacterAvatarResolver.resolve(item.character, avatarOverride)
    Row(
        Modifier.fillMaxWidth().semantics {
            role = Role.Button
            stateDescription = if (item.isOnline) "在线" else "离线"
        }.pressableV5(onClick, isNight = tokens.backdrop.isDark).padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Avatar(
            avatarUrl = avatar.avatarUrl, emoji = avatar.emoji, backgroundColor = auraColorFor(item.character.name),
            size = 52.dp, showRing = true, showOnlineRing = item.isOnline
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val stacked = LocalDensity.current.fontScale * LocalFontScale.current > 1.4f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
