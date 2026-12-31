package com.companion.cc.ui.character

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.companion.cc.ui.designsystem.materialBacking
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.cc.domain.model.Attitude
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.ui.chat.MarkdownText
import com.companion.cc.ui.components.CompanionAvatar
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.V9PMTextField
import com.companion.cc.ui.theme.GlassBottomDock
import com.companion.cc.ui.designsystem.staggerRise
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.theme.LocalVisualTheme

/**
 * V9PM 试聊屏：创建前测试对话。
 * 未入库草稿直接对话——顶栏态度徽章实时反映脾气状态机，返回向导可继续调整。
 */
@Composable
fun CharacterTestChatScreen(
    onNavigateBack: () -> Unit,
    viewModel: CharacterPreviewViewModel = hiltViewModel(),
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val isSending by viewModel.isSending.collectAsStateWithLifecycle()
    val attitude by viewModel.attitude.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    val draft by CharacterPreviewStore.draft.collectAsStateWithLifecycle()
    val characterName = draft?.name ?: "草稿已失效"

    val tokens = LocalVisualTheme.current.tokens
    val largeText = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() > 36.dp }
    val listState = rememberLazyListState()
    var input by rememberSaveable(draft?.id) { mutableStateOf("") }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 48.dp, start = 8.dp, end = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            V9PMIconButton(
                icon = Icons.Default.ArrowBack,
                contentDescription = "返回",
                onClick = onNavigateBack,
                size = 48.dp,
                tint = MaterialTheme.colorScheme.onSurface
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "试聊 · $characterName",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "试聊不写入正式记忆，返回可继续调整",
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val attLabel = when (attitude) {
                Attitude.WARM -> "亲昵"
                Attitude.NEUTRAL -> "正常"
                Attitude.UPSET -> "闹别扭"
                Attitude.COLD -> "冷战"
            }
            val attColor = when (attitude) {
                Attitude.WARM -> tokens.status.success
                Attitude.NEUTRAL -> tokens.contentSecondary
                Attitude.UPSET -> tokens.status.warning
                Attitude.COLD -> tokens.status.info
            }
            Text(
                text = attLabel,
                color = attColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .border(1.dp, attColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        Divider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
        ) {
            items(messages) { msg ->
                PreviewBubble(
                    role = msg.role,
                    content = msg.content,
                    isStreaming = msg.isStreaming,
                    avatarEmoji = draft?.avatar ?: (draft?.name?.take(1) ?: "🎭"),
                    avatarUrl = draft?.avatar?.takeIf { it.startsWith("http") },
                    action = msg.action,
                )
            }
            if (isSending && messages.lastOrNull()?.isStreaming != true) {
                item {
                    Text(
                        "…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (draft == null) {
            TextButton(onClick = onNavigateBack, modifier = Modifier.fillMaxWidth()) { Text("返回角色编辑") }
            return@Column
        }
        failed?.let { text ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("未发出：$text", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { viewModel.send(text) }, enabled = !isSending) { Text("重试") }
            }
        }
        GlassBottomDock(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                V9PMTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = "跟 TA 说点什么…",
                    modifier = Modifier.weight(1f),
                    singleLine = false,
                    maxLines = if (largeText) 2 else 4
                )
                V9PMIconButton(
                    icon = Icons.Default.Send,
                    contentDescription = "发送",
                    onClick = {
                        if (viewModel.send(input)) input = ""
                    },
                    enabled = input.isNotBlank() && !isSending,
                    size = 48.dp,
                    selected = input.isNotBlank() && !isSending
                )
            }
        }
    }
}

@Composable
private fun PreviewBubble(
    role: MessageRole,
    content: String,
    isStreaming: Boolean,
    avatarEmoji: String,
    avatarUrl: String?,
    action: String? = null,
) {
    val isUser = role == MessageRole.USER
    val bubbleShape = if (isUser)
        RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 10.dp, bottomStart = 22.dp)
    else
        RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 22.dp, bottomStart = 10.dp)

    val tokens = LocalVisualTheme.current.tokens
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .staggerRise(played = true, index = 0, durationMillis = AuroraDuration.Select),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isUser) {
            CompanionAvatar(avatarUrl = avatarUrl, emoji = avatarEmoji, size = 36.dp)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier
                .widthIn(max = LocalConfiguration.current.screenWidthDp.dp * 0.75f)
                .clip(bubbleShape).materialBacking()
                .then(if (isUser) Modifier.background(tokens.accent.copy(alpha = .09f)) else Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (content.isNotBlank()) {
                MarkdownText(
                    text = content,
                    color = tokens.contentPrimary
                )
            }
            if (!isUser && !isStreaming && !action.isNullOrBlank()) {
                Text(
                    text = action,
                    color = tokens.contentSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}
