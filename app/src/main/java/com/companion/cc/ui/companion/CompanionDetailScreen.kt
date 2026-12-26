package com.companion.cc.ui.companion

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.model.CharacterAvatarResolver
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.components.CompanionAvatar
import com.companion.cc.ui.components.UtilitySection
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.V9PMTopBar
import com.companion.cc.ui.designsystem.auroraScreenBackground
import com.companion.cc.ui.settings.AvatarSettingsDialog
import com.companion.cc.ui.theme.LocalVisualTheme
import java.util.concurrent.TimeUnit

@Composable
fun CompanionDetailScreen(
    companionId: String,
    onNavigateBack: () -> Unit,
    onStartChat: ((String) -> Unit)? = null,
    onEditCharacter: ((String) -> Unit)? = null,
    extraActions: (@Composable (ChatCharacter) -> Unit)? = null,
    viewModel: CompanionDetailViewModel = hiltViewModel()
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, companionId, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.setCompanion(companionId) }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.auroraScreenBackground(LocalVisualTheme.current.tokens.backdrop.isDark),
        topBar = {
            V9PMTopBar(title = { Text("角色详情") }, onNavigateBack = onNavigateBack,
                modifier = Modifier.statusBarsPadding())
        },
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding(), contentAlignment = Alignment.Center) {
            when (val current = state) {
                CompanionDetailUiState.Loading -> CircularProgressIndicator()
                CompanionDetailUiState.Missing -> Text("无法加载该角色，可能已被删除或无权访问", Modifier.padding(24.dp))
                is CompanionDetailUiState.Failure -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(current.message)
                    TextButton(onClick = { viewModel.setCompanion(companionId) }) { Text("重试") }
                }
                is CompanionDetailUiState.Content -> if (current.character.id == companionId) {
                    key(current.userId, companionId) {
                        CompanionDetailContent(current, viewModel::saveAvatar, onStartChat, onEditCharacter, extraActions)
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanionDetailContent(
    state: CompanionDetailUiState.Content,
    onSaveAvatar: (String?) -> Unit,
    onStartChat: ((String) -> Unit)?,
    onEditCharacter: ((String) -> Unit)?,
    extraActions: (@Composable (ChatCharacter) -> Unit)?
) {
    val character = state.character
    val resolvedAvatar = remember(state.avatar, character) { CharacterAvatarResolver.resolve(character, state.avatar) }
    var showAvatarDialog by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            CompanionAvatar(avatarUrl = resolvedAvatar.avatarUrl, emoji = resolvedAvatar.emoji, size = 120.dp)
            V9PMIconButton(Icons.Default.Edit, "更换头像", { showAvatarDialog = true },
                tint = MaterialTheme.colorScheme.primary)
        }
        Text(character.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        if (state.introduction.isNotBlank()) {
            Text(state.introduction, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onStartChat != null) V9PMActionButton("开始对话", { onStartChat(character.id) }, Modifier.weight(1f))
            if (character.isCustom() && onEditCharacter != null) {
                V9PMActionButton("编辑角色", { onEditCharacter(character.id) }, Modifier.weight(1f))
            }
        }
        com.companion.cc.ui.voice.CharacterVoicePreview(character.id, state.voiceConfig)
        extraActions?.invoke(character)
        WardrobeSection(state.userId, character)
        UtilitySection("生活背景") {
            Text(state.background.ifBlank { "还没有填写生活背景" })
        }
        DailyLifeSection(state.life)
        UtilitySection("共同经历") {
            if (state.firstMetTimestamp == null) {
                Text("还没有聊天记录")
            } else {
                InfoRow("相识", formatTimeSince(state.firstMetTimestamp))
                InfoRow("聊天", when {
                    state.messageCount < 50 -> "刚开始认识"
                    state.messageCount < 200 -> "聊了不少"
                    state.messageCount < 500 -> "聊了好久了"
                    else -> "老朋友了"
                })
            }
        }
    }
    if (showAvatarDialog) {
        AvatarSettingsDialog(
            currentAvatarUrl = state.avatar,
            title = "设置${character.name}的头像",
            onDismiss = { showAvatarDialog = false },
            onAvatarSelected = { uri -> onSaveAvatar(uri?.toString()); showAvatarDialog = false },
            onClearAvatar = { onSaveAvatar(null); showAvatarDialog = false }
        )
    }
}

@Composable
private fun DailyLifeSection(life: CompanionLifeSummary?) {
    UtilitySection("角色日常 · 虚构") {
        if (life == null) {
            Text("暂时没有可展示的日常")
        } else {
            Text("根据角色设定与作息推演，不是你们的共同经历。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            InfoRow(if (life.resting) "休息中" else "此刻", life.activity)
            InfoRow("心情", life.mood)
            InfoRow("兴趣", life.interest)
            InfoRow("今天的小事", life.event)
            InfoRow("下一步", life.shortPlan)
            InfoRow("心愿", life.longGoal)
            InfoRow("关系阶段", life.relationshipStage)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(2.5f), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatTimeSince(timestamp: Long): String {
    val days = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - timestamp)
    return when {
        days < 7 -> "刚认识"
        days < 30 -> "认识${days}天了"
        days < 365 -> "认识${days / 30}个月了"
        else -> "认识${days / 365}年了"
    }
}
