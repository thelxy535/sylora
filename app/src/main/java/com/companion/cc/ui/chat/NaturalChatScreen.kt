package com.companion.cc.ui.chat

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import com.companion.cc.ui.designsystem.AuroraDuration
import com.companion.cc.ui.designsystem.smoothCorner
import com.companion.cc.ui.designsystem.MaterialStyle
import com.companion.cc.ui.designsystem.auroraMotionEnabled
import com.companion.cc.ui.designsystem.bubbleLongPress
import com.companion.cc.ui.designsystem.materialSurface
import com.companion.cc.ui.designsystem.pressableV5
import com.companion.cc.ui.chat.components.EmoMiniBar
import com.companion.cc.ui.designsystem.AuroraDay
import com.companion.cc.ui.designsystem.AuroraNight
import com.companion.cc.ui.designsystem.AuroraChatTokens
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.chat.dialogueBubbles
import com.companion.cc.ui.theme.FluxImmersiveBackdrop
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.ResolvedCharacterAvatar
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.companions
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.ui.chat.components.EmotionalStatsDialog
import com.companion.cc.ui.chat.components.EmotionalTimelineDialog
import com.companion.cc.ui.voice.VoicePlaybackBar
import com.companion.cc.ui.voice.rememberChatVoice
import com.companion.cc.ui.components.TagSelectionDialog
import com.companion.cc.ui.components.TagManagementDialog
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.components.CompanionAvatar
import com.companion.cc.ui.components.UserAvatar
import com.companion.cc.ui.settings.AvatarSettingsDialog
import com.companion.cc.ui.theme.CompactGlassSurface
import com.companion.cc.ui.theme.GlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.util.NetworkState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/**
 * 自然聊天界面
 *
 * - 消息气泡（对白 + 动作分离显示）
 * - 流式逐字动画（仅对正在流式传输的消息播放）
 * - 顶部动态状态（正在思考 / 正在回复 / 离线 / 最后活跃时间）
 * - 语音输入、错误重试、离线横幅
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NaturalChatScreen(
    onOpenModels: () -> Unit,
    companionId: String,
    onNavigateBack: () -> Unit,
    onNavigateToTrace: (String) -> Unit,
    onNavigateToReview: () -> Unit,
    onNavigateToMemory: () -> Unit = {},
    onNavigateToStats: () -> Unit = {},
    onNavigateToData: () -> Unit = {},
    onNavigateToFavorites: () -> Unit = {},
    onNavigateToCompanionDetail: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel(),
    initialMessageId: String? = null
) {
    // 初始化时传递角色信息到 ViewModel（单参数调用）
    LaunchedEffect(companionId) {
        viewModel.setCharacter(companionId)
    }

    val latest by viewModel.messages.collectAsStateWithLifecycle()
    val window by viewModel.window.collectAsStateWithLifecycle()
    val focusId by viewModel.focusId.collectAsStateWithLifecycle()
    val messages = window ?: latest
    val canAppend by viewModel.canAppend.collectAsStateWithLifecycle()
    val failed by viewModel.failedDraft.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsState()
    val error by viewModel.error.collectAsState()
    val networkState by viewModel.networkState.collectAsState()
    val usesLocalTestEndpoint by viewModel.usesLocalTestEndpoint.collectAsState()
    val isLocalModel by viewModel.isLocalModel.collectAsState()
    val latestStreamingMessageId by viewModel.latestStreamingMessageId.collectAsState()
    val activeStream by viewModel.activeStream.collectAsState()
    val sendState by viewModel.sendState.collectAsState()
    val customCharacterName by viewModel.customCharacterName.collectAsState()
    val characterMissing by viewModel.characterMissing.collectAsState()
    val currentCharacter by viewModel.currentCharacter.collectAsState()
    val portraitViewModel: PortraitViewModel = hiltViewModel()
    val userId by portraitViewModel.userId.collectAsStateWithLifecycle()
    val owner by viewModel.owner.collectAsStateWithLifecycle()
    if (owner.isBlank() || owner != userId) return
    LaunchedEffect(owner, companionId, initialMessageId) {
        if (!initialMessageId.isNullOrBlank()) viewModel.locate(initialMessageId)
    }
    val quotes by produceState<Map<String, Message>>(emptyMap(), owner, companionId, messages) {
        value = emptyMap()
        try {
            value = viewModel.quotes(messages)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // The original message may have been removed. Keep the conversation usable.
        }
    }
    val character = currentCharacter?.takeIf {
        it.id == companionId && !characterMissing && (it !is ChatCharacter.Custom || it.userId == userId)
    }
    val portrait = rememberPortraitPanel(character, portraitViewModel)

    // 头像状态
    val userAvatar by viewModel.userAvatar.collectAsState()
    val companionAvatar by viewModel.companionAvatar.collectAsState()

    // 头像更换对话框状态
    var showUserAvatarDialog by remember { mutableStateOf(false) }
    var showCompanionAvatarDialog by remember { mutableStateOf(false) }

    // 是否离线
    val isOffline = networkState is NetworkState.Offline && !usesLocalTestEndpoint && !isLocalModel

    // 图片选择状态
    var selectedImageUri by remember(userId, companionId, isLocalModel) { mutableStateOf<Uri?>(null) }

    var pickerOwner by remember(owner, companionId, isLocalModel) { mutableStateOf(false) }
    // 图片选择器（相册）
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (pickerOwner && !isLocalModel) selectedImageUri = uri
        pickerOwner = false
    }

    // 发送/回复状态是唯一的 typing 来源，避免依赖不会更新的时间戳变量
    val shouldShowTyping = sendState is ChatSendState.Sending || sendState is ChatSendState.Streaming

    // 新功能状态
    // V9PM 状态本地化：emotionalState 由 EmoMiniBar 内部收集（重组局部化）
    // V9PM 状态本地化：conversationStats 由 EmotionalStatsDialog 内部收集
    val isListening by viewModel.isListening.collectAsState()
    val autoPlay by viewModel.autoPlayTTS.collectAsStateWithLifecycle()
    val materialName by viewModel.materialStyle.collectAsStateWithLifecycle()
    val material = remember(materialName) {
        MaterialStyle.entries.firstOrNull { it.name == materialName } ?: MaterialStyle.GLASS
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember(owner, companionId) { SnackbarHostState() }
    val context = LocalContext.current

    var inputText by remember(owner, companionId) { mutableStateOf(viewModel.getDraft(companionId)) }
    val voice = rememberChatVoice(viewModel, owner, companionId, character?.name ?: companionId) { text ->
        inputText += text
        viewModel.saveDraft(companionId, inputText)
    }
    var reply by remember(owner, companionId) { mutableStateOf<Message?>(null) }
    var editing by remember(owner, companionId) { mutableStateOf<Message?>(null) }
    var branches by remember(owner, companionId) { mutableStateOf<Message?>(null) }
    var searchOpen by remember(owner, companionId) { mutableStateOf(false) }
    var selectedMessage by remember(userId, companionId) { mutableStateOf<Message?>(null) }
    var showMenu by remember(userId, companionId) { mutableStateOf(false) }
    val latestTrace by viewModel.latestMemoryRetrievalTrace.collectAsStateWithLifecycle()
    val openTrace: (() -> Unit)? = latestTrace?.forChat(userId, companionId)?.let { reference ->
        { showMenu = false; onNavigateToTrace(reference.traceId) }
    }
    var showStatsPanel by remember { mutableStateOf(false) }
    var showTimelineDialog by remember { mutableStateOf(false) }
    var showTagDialog by remember { mutableStateOf(false) }
    var showTagManagementDialog by remember { mutableStateOf(false) }
    var timelineData by remember { mutableStateOf<List<com.companion.cc.ui.chat.components.EmotionalTimelinePoint>>(emptyList()) }
    val clipboardManager = LocalClipboardManager.current

    val companion = remember(companionId) {
        companions.find { it.id == companionId } ?: companions[0]
    }

    val avatar = remember(companionAvatar, companion) { ResolvedCharacterAvatar(companionAvatar, companion.emoji) }

    // 错误提示（可重试的错误带重试按钮）
    LaunchedEffect(error) {
        error?.let { chatError ->
            val result = snackbarHostState.showSnackbar(
                message = chatError.userMessage,
                actionLabel = if (chatError.canRetry) "重试" else "关闭",
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed && chatError.canRetry) {
                viewModel.retryLastMessage()
            } else {
                viewModel.clearError()
            }
        }
    }

    ChatConversation(
        userId = userId,
        companionId = companionId,
        name = character?.name ?: customCharacterName ?: companion.name,
        avatar = avatar,
        userAvatar = userAvatar,
        portrait = portrait,
        emotion = viewModel.emotionalState,
        life = viewModel.life,
        messages = messages,
        activeStream = activeStream.takeIf { window == null },
        latestStreamingMessageId = latestStreamingMessageId,
        isLoading = isLoading,
        shouldShowTyping = shouldShowTyping,
        isOffline = isOffline,
        isLocalModel = isLocalModel,
        onNavigateBack = onNavigateBack,
        onMenuClick = { showMenu = true },
        onAvatarLongPress = onNavigateToCompanionDetail,
        onEmotionsClick = {
            scope.launch {
                timelineData = viewModel.getEmotionalTimeline(companionId)
                showTimelineDialog = true
            }
        },
        onMessageLongPress = { if (it.id != latestStreamingMessageId) selectedMessage = it },
        snackbarHostState = snackbarHostState,
        onTraceClick = if (window == null) openTrace else null,
        focusId = focusId,
        quotes = quotes,
        onLocate = viewModel::locate,
        onLatest = viewModel::showLatest,
        composer = { immersive ->
                VoicePlaybackBar(voice)
                if (characterMissing) {
                    Text(
                        text = "角色不存在或无权访问",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                ComposerStatus(reply, failed, isLoading, canAppend,
                    onCancelReply = { reply = null }, onStop = viewModel::stopSending,
                    onRetry = viewModel::retryLastMessage, onDiscard = viewModel::discardFailure)
                ChatInputBar(
                    message = inputText,
                    onMessageChange = { inputText = it; viewModel.saveDraft(companionId, it) },
                    onSend = {
                        val image = selectedImageUri
                        val accepted = if (image == null) viewModel.sendMessage(companionId, inputText, reply?.id)
                            else viewModel.sendMessageWithImage(companionId, inputText, image, reply?.id)
                        if (accepted) {
                            selectedImageUri = null
                            inputText = ""
                            reply = null
                            viewModel.clearDraft(companionId)
                        }
                    },
                    onImageClick = {
                        // 打开图片选择器
                        pickerOwner = true
                        imagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onVoiceClick = voice::toggleInput,
                    selectedImageUri = selectedImageUri,
                    showImageButton = !isLocalModel && !isLoading,
                    onClearImage = { selectedImageUri = null },
                    isSending = isLoading,
                    allowSend = failed == null && (!isLoading || canAppend && selectedImageUri == null),
                    enabled = !characterMissing && character != null,
                    showVoiceButton = true,
                    isListening = isListening,
                    material = material,
                    immersive = immersive
                )
        }
    )

    if (searchOpen) HistorySearchDialog(viewModel) {
        searchOpen = false
        viewModel.clearSearch()
    }
    editing?.let { row ->
        EditMessageDialog(row, onDismiss = { editing = null }) { content ->
            if (viewModel.editMessage(row.id, content, companionId)) {
                editing = null
                reply = null
            }
        }
    }
    branches?.let { row ->
        BranchDialog(row, viewModel, onDismiss = { branches = null }) { alternative ->
            viewModel.switchBranch(row.id, alternative.id)
            branches = null
            reply = null
        }
    }

    // 消息操作菜单
    selectedMessage?.let { message ->
        MessageActionsMenu(
            message = message,
            onDismiss = { selectedMessage = null },
            onReply = { reply = message; selectedMessage = null },
            onPlay = { selectedMessage = null; voice.play(message) },
            canRevise = !isLoading && failed == null,
            onEdit = { editing = message; selectedMessage = null },
            onGenerate = { reply = null; viewModel.regenerate(message.id); selectedMessage = null },
            onBranches = { branches = message; selectedMessage = null },
            onCopy = {
                clipboardManager.setText(AnnotatedString(message.content))
                selectedMessage = null
                scope.launch {
                    snackbarHostState.showSnackbar("已复制到剪贴板")
                }
            },
            onDelete = {
                viewModel.deleteMessage(message.id)
                selectedMessage = null
                if (reply?.id == message.id) reply = null
            },
            onProposeMemory = {
                selectedMessage = null
                scope.launch {
                    val capture = try {
                        viewModel.proposeMemory(message)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        snackbarHostState.showSnackbar("未能整理记忆，请稍后重试")
                        return@launch
                    }
                    val notice = when {
                        capture.pending > 0 && capture.saved > 0 -> "已记住 ${capture.saved} 条，另有 ${capture.pending} 条待确认"
                        capture.pending > 0 -> "有 ${capture.pending} 条内容，想让我记住吗？"
                        capture.saved > 0 -> "已记住 ${capture.saved} 条偏好"
                        else -> "没有新的个人陈述，或这条记忆已处理过"
                    }
                    val result = snackbarHostState.showSnackbar(
                        message = notice, actionLabel = when {
                            capture.pending > 0 -> "去选择"
                            capture.saved > 0 -> "查看"
                            else -> null
                        },
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        if (capture.pending > 0) onNavigateToReview() else onNavigateToMemory()
                    }
                }
            },
            onMarkImportant = {
                viewModel.updateMessageImportance(message.id, 90)
                selectedMessage = null
                scope.launch {
                    snackbarHostState.showSnackbar("已标记为重要")
                }
            },
            onToggleFavorite = {
                viewModel.toggleMessageFavorite(message.id)
                selectedMessage = null
                val text = if (!message.isFavorited) "已添加到收藏" else "已取消收藏"
                scope.launch {
                    snackbarHostState.showSnackbar(text)
                }
            },
            onAddTag = {
                // 打开标签选择对话框
                showTagDialog = true
            },
            onShare = {
                // 分享消息功能
                val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, message.content)
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "来自 CC-Switch 的消息")
                }
                context.startActivity(android.content.Intent.createChooser(shareIntent, "分享消息"))
                selectedMessage = null
            }
        )
    }

    if (showMenu) {
        BackHandler { showMenu = false }
        FunctionMenu(
            onDismiss = { showMenu = false },
            onSearchClick = { showMenu = false; searchOpen = true },
            onOpenModels = { showMenu = false; onOpenModels() },
            onReview = { showMenu = false; onNavigateToReview() },
            onCall = { showMenu = false; voice.openCall() },
            onVoice = { showMenu = false; voice.openVoice() },
            autoPlay = autoPlay,
            onToggleAutoPlay = { viewModel.setAutoPlayTTS(!autoPlay); showMenu = false },
            onMemoryClick = { showMenu = false; onNavigateToMemory() },
            onTraceClick = openTrace,
            onStatsClick = { showMenu = false; onNavigateToStats() },
            onDataClick = { showMenu = false; onNavigateToData() },
            onFavoritesClick = { showMenu = false; onNavigateToFavorites() }
        )
    }

    // 情感状态面板（弹出式）
    if (showStatsPanel) {
        EmotionalStatsDialog(
            emotionalStateFlow = viewModel.emotionalState,
            conversationStatsFlow = viewModel.conversationStats,
            onDismiss = { showStatsPanel = false }
        )
    }

    // 情感历史时间线对话框
    if (showTimelineDialog) {
        EmotionalTimelineDialog(
            timelineData = timelineData,
            onDismiss = { showTimelineDialog = false }
        )
    }

    // 标签选择对话框
    if (showTagDialog && selectedMessage != null) {
        val availableTags by viewModel.getUserTags().collectAsState(initial = emptyList())
        val messageTags by viewModel.getMessageTags(selectedMessage!!.id).collectAsState(initial = emptyList())

        TagSelectionDialog(
            messageId = selectedMessage!!.id,
            availableTags = availableTags,
            selectedTags = messageTags,
            onDismiss = {
                showTagDialog = false
                selectedMessage = null
            },
            onTagToggle = { tag ->
                val isSelected = messageTags.any { it.id == tag.id }
                if (isSelected) {
                    viewModel.removeTagFromMessage(selectedMessage!!.id, tag.id)
                } else {
                    viewModel.addTagToMessage(selectedMessage!!.id, tag.id)
                }
            },
            onCreateTag = { name, color ->
                viewModel.createTag(name, color)
            },
            onManageTags = {
                showTagDialog = false
                showTagManagementDialog = true
            }
        )
    }

    // 标签管理对话框
    if (showTagManagementDialog) {
        val allTags by viewModel.getUserTags().collectAsState(initial = emptyList())

        TagManagementDialog(
            tags = allTags,
            onDismiss = {
                showTagManagementDialog = false
                selectedMessage = null
            },
            onDeleteTag = { tag ->
                viewModel.deleteTag(tag)
            },
            onCreateTag = { name, color ->
                viewModel.createTag(name, color)
            }
        )
    }

    // 用户头像更换对话框
    if (showUserAvatarDialog) {
        AvatarSettingsDialog(
            currentAvatarUrl = userAvatar,
            title = "设置我的头像",
            onDismiss = { showUserAvatarDialog = false },
            onAvatarSelected = { uri ->
                viewModel.saveUserAvatar(uri.toString())
                showUserAvatarDialog = false
            },
            onClearAvatar = {
                viewModel.saveUserAvatar(null)
            }
        )
    }

    // AI 伴侣头像更换对话框
    if (showCompanionAvatarDialog) {
        AvatarSettingsDialog(
            currentAvatarUrl = companionAvatar,
            title = "设置${companion.name}的头像",
            onDismiss = { showCompanionAvatarDialog = false },
            onAvatarSelected = { uri ->
                viewModel.saveCompanionAvatar(companionId, uri.toString())
                showCompanionAvatarDialog = false
            },
            onClearAvatar = {
                viewModel.saveCompanionAvatar(companionId, null)
            }
        )
    }
}

internal fun MemoryRetrievalTraceReference.forChat(userId: String?, companionId: String) =
    takeIf { it.userId == userId && it.companionId == companionId }

/** Both modes share the same composer, navigation guard and message source. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun ChatConversation(
    userId: String?,
    companionId: String,
    name: String,
    avatar: ResolvedCharacterAvatar,
    userAvatar: String?,
    portrait: PortraitPanel?,
    emotion: StateFlow<EmotionalState>,
    life: StateFlow<com.companion.cc.domain.character.CompanionLife?>,
    messages: List<Message>,
    activeStream: ActiveStreamState?,
    latestStreamingMessageId: String?,
    isLoading: Boolean,
    shouldShowTyping: Boolean,
    isOffline: Boolean,
    isLocalModel: Boolean,
    onNavigateBack: () -> Unit,
    onMenuClick: () -> Unit,
    onAvatarLongPress: () -> Unit,
    onEmotionsClick: () -> Unit,
    onMessageLongPress: (Message) -> Unit,
    snackbarHostState: SnackbarHostState,
    onTraceClick: (() -> Unit)? = null,
    focusId: String? = null,
    quotes: Map<String, Message> = emptyMap(),
    onLocate: ((String) -> Unit)? = null,
    onLatest: (() -> Unit)? = null,
    composer: @Composable ColumnScope.(Boolean) -> Unit
) {
    // Key the choice to the account and character, not to an asynchronously loaded album.
    var immersive by key(userId, companionId) { rememberSaveable { mutableStateOf(false) } }
    var hudOpen by remember(userId, companionId) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val exitScope = rememberCoroutineScope()
    var isExiting by remember { mutableStateOf(false) }
    var frozenPadding by remember { mutableStateOf(0.dp) }
    SideEffect { if (!isExiting) frozenPadding = navBarPadding }
    val onBack: () -> Unit = {
        if (hudOpen) {
            hudOpen = false
        } else if (immersive) {
            immersive = false
        } else if (focusId != null && onLatest != null) {
            onLatest()
        } else if (!isExiting) {
            isExiting = true
            focus.clearFocus()
            if (ime.getBottom(density) > 0) {
                keyboard?.hide()
                exitScope.launch {
                    kotlinx.coroutines.delay(160)
                    onNavigateBack()
                }
            } else {
                onNavigateBack()
            }
        }
    }
    BackHandler(enabled = !isExiting, onBack = onBack)

    // Keep the reverse-list anchor when returning from the stage unless a new turn arrived.
    val listState = key(userId, companionId) { rememberLazyListState() }
    val latest = messages.lastOrNull()
    val latestId = latest?.id
    var lastListId by remember(userId, companionId) { mutableStateOf(latestId) }
    val currentTurn = latest?.takeIf { it.companionId == companionId && it.userId == userId }
    val stream = activeStream?.takeIf {
        userId != null && it.companionId == companionId && (latest == null || currentTurn != null)
    }
    val nearLatest by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }
    var leftList by remember(userId, companionId) { mutableStateOf(false) }
    var wasFocused by remember(userId, companionId) { mutableStateOf(false) }
    val typingItem = focusId == null && shouldShowTyping && stream?.text.isNullOrBlank()
    LaunchedEffect(focusId, immersive, latestId, typingItem) {
        if (focusId != null) {
            immersive = false
            wasFocused = true
            val index = messages.indexOfLast { it.id == focusId }
            if (index >= 0) listState.scrollToItem(messages.lastIndex - index)
        } else if (immersive) {
            leftList = true
        } else {
            if (wasFocused || latestId != lastListId && (nearLatest || leftList || latest?.role == MessageRole.USER) ||
                typingItem && nearLatest) listState.scrollToItem(0)
            lastListId = latestId
            leftList = false
            wasFocused = false
        }
    }

    val motion = auroraMotionEnabled()
    val editing = ime.getBottom(density) > 0
    LaunchedEffect(editing) { if (editing) hudOpen = false }
    if (immersive) FluxImmersiveBackdrop(Modifier.fillMaxSize())
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(Modifier.padding(top = ChatStatusBarSpace, start = 10.dp, end = 10.dp).fillMaxWidth()) {
                ChatTopBar(
                    name = name,
                    avatar = avatar,
                    isLocalModel = isLocalModel,
                    immersive = immersive,
                    expanded = hudOpen,
                    onToggleHud = { focus.clearFocus(); hudOpen = !hudOpen },
                    onToggleMode = { hudOpen = false; if (focusId != null) onLatest?.invoke(); immersive = !immersive },
                    onNavigateBack = onBack,
                    onMenuClick = { focus.clearFocus(); hudOpen = false; onMenuClick() },
                    onAvatarLongPress = onAvatarLongPress,
                    isLoading = isLoading && stream?.text.isNullOrBlank(),
                    shouldShowTyping = shouldShowTyping,
                    isOffline = isOffline,
                    lastMessage = currentTurn
                )
                AnimatedVisibility(
                    visible = hudOpen && !editing,
                    enter = if (motion) expandVertically(tween(AuroraDuration.Fade)) else EnterTransition.None,
                    exit = if (motion) shrinkVertically(tween(AuroraDuration.Fade)) else ExitTransition.None
                ) {
                    key(userId, companionId) {
                        EmoMiniBar(emotion, life, onEmotionsClick, onAvatarLongPress, portrait?.open)
                    }
                }
            }
        },
        bottomBar = {
            // IME and navigation bar insets overlap on edge-to-edge windows.
            val bottom = if (isExiting) frozenPadding else maxOf(navBarPadding, ime.asPaddingValues().calculateBottomPadding())
            Column(Modifier.padding(bottom = bottom)) { composer(immersive) }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            AnimatedVisibility(
                visible = isOffline,
                enter = if (motion) fadeIn(tween(AuroraDuration.Fade)) else EnterTransition.None,
                exit = if (motion) fadeOut(tween(AuroraDuration.Fade)) else ExitTransition.None
            ) {
                CompactGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.errorContainer,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudOff,
                            contentDescription = "离线",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "当前离线，仅可查看历史消息",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            val conversationArea = Modifier.fillMaxWidth().weight(1f).pointerInput(keyboard, focus) {
                detectTapGestures {
                    keyboard?.hide()
                    focus.clearFocus()
                }
            }
            if (immersive) {
                ImmersiveChat(
                    name = name,
                    panel = portrait,
                    emotion = emotion,
                    replying = shouldShowTyping,
                    latest = currentTurn,
                    stream = stream,
                    onMessageLongPress = onMessageLongPress,
                    modifier = conversationArea
                )
            } else if (latest == null || currentTurn != null) {
                // Room can still hold the previous owner's snapshot while the new query starts.
                // Dispose its lazy composition immediately, including cached trace and message actions.
                if (portrait != null) PortraitStage(portrait, emotion, shouldShowTyping, currentTurn)
                if (focusId != null || !nearLatest) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (focusId != null) "历史消息" else "正在查看较早消息", Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = {
                            if (focusId != null) onLatest?.invoke() else exitScope.launch { listState.scrollToItem(0) }
                        }) { Text("回到最新") }
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = conversationArea,
                    contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp),
                    reverseLayout = true
                ) {
                    if (typingItem) {
                        item(contentType = "typing") { TypingIndicator() }
                    }
                    // A trace identifies a retrieval, not a message or a count of cited memories.
                    if (onTraceClick != null && !shouldShowTyping && currentTurn?.role == MessageRole.ASSISTANT &&
                        currentTurn.origin == "chat") {
                        item {
                            Row(Modifier.padding(start = 16.dp).clip(RoundedCornerShape(20.dp))
                                .clickable(role = Role.Button, onClick = onTraceClick)
                                .heightIn(min = 48.dp).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val tint = MaterialTheme.colorScheme.onSurfaceVariant
                                Icon(Icons.Default.History, null, Modifier.size(17.dp), tint)
                                Text("为什么记得？", style = MaterialTheme.typography.labelSmall, color = tint)
                                Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp), tint)
                            }
                        }
                    }
                    itemsIndexed(messages.asReversed(), key = { _, message -> message.id },
                        contentType = { _, message -> message.role }) { index, message ->
                        if (message.userId != userId || message.companionId != companionId) return@itemsIndexed
                        // A Room placeholder stays blank even after the first stream chunk arrives.
                        val streamText = stream?.takeIf { it.assistantMessageId == message.id }?.text
                        if (message.role == MessageRole.ASSISTANT && message.id == latestStreamingMessageId &&
                            message.content.isBlank() && streamText.isNullOrBlank()
                        ) return@itemsIndexed

                        val showTimeDivider = index == messages.size - 1 ||
                            message.timestamp - messages[messages.size - index - 2].timestamp > 2L * 3_600_000L
                        val highlight = if (message.id == focusId) Modifier.background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier
                        Column(highlight) {
                            if (showTimeDivider) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = remember(message.timestamp) { formatTime(message.timestamp) },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 6.dp)
                                    )
                                }
                            }
                            MessageBubble(
                                message = message,
                                name = name,
                                userAvatar = userAvatar,
                                onLongPress = { onMessageLongPress(message) },
                                shouldStream = message.id == latestStreamingMessageId,
                                streamText = streamText,
                                quote = quotes[message.replyToId],
                                onLocate = onLocate
                            )
                        }
                    }
                }
            }
        }
    }
}

// CCApp draws the status strip over this edge-to-edge scene.
private val ChatStatusBarSpace = 48.dp

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ChatTopBar(
    name: String,
    avatar: ResolvedCharacterAvatar,
    isLocalModel: Boolean,
    immersive: Boolean,
    expanded: Boolean,
    onToggleHud: () -> Unit,
    onToggleMode: () -> Unit,
    onNavigateBack: () -> Unit,
    onMenuClick: () -> Unit,
    onAvatarLongPress: () -> Unit = {},
    isLoading: Boolean = false,
    shouldShowTyping: Boolean = false,
    isOffline: Boolean = false,
    lastMessage: Message?
) {
    val visualTheme = LocalVisualTheme.current
    val colors = MaterialTheme.colorScheme
    val statusText = if (lastMessage != null) {
        val diff = System.currentTimeMillis() - lastMessage.timestamp
        when {
            diff < 60_000 -> "刚刚活跃"
            diff < 3_600_000 -> "${diff / 60_000}分钟前活跃"
            diff < 86_400_000 -> "${diff / 3_600_000}小时前活跃"
            else -> "空闲中"
        }
    } else {
        "等待开始对话"
    }
    val statusColor = when {
        isLoading -> visualTheme.tokens.status.warning
        shouldShowTyping -> visualTheme.tokens.status.success
        isOffline -> visualTheme.tokens.contentMuted
        else -> visualTheme.tokens.status.info
    }
    val activity = when {
        isLoading -> "正在思考…"
        shouldShowTyping -> "正在回复…"
        isOffline -> "离线模式"
        else -> statusText
    }
    val disclosure = if (expanded) "收起角色状态" else "展开角色状态"
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onNavigateBack) {
            Icon(Icons.Default.ChevronLeft, if (immersive) "返回消息列表" else "返回", tint = colors.onSurface)
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val em = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.fontSize.toDp() }
            val showAvatar = !immersive && maxWidth >= 70.dp + em * 6
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showAvatar) {
                    Box(Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                        role = Role.Button, onClickLabel = "角色详情", onClick = onAvatarLongPress,
                        onLongClick = onAvatarLongPress
                    ), contentAlignment = Alignment.Center) {
                        CompanionAvatar(avatarUrl = avatar.avatarUrl, emoji = avatar.emoji, size = 36.dp)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .combinedClickable(role = Role.Button, onClickLabel = disclosure, onClick = onToggleHud,
                        onLongClickLabel = "角色详情", onLongClick = onAvatarLongPress)
                    .semantics {
                        contentDescription = disclosure
                        stateDescription = if (isLocalModel) "本机对话，$activity" else activity
                    }, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            null, Modifier.size(18.dp), colors.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(6.dp).background(statusColor, CircleShape))
                        Text(if (isLocalModel) "本机对话" else activity, style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        IconButton(onClick = onToggleMode) {
            Icon(if (immersive) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if (immersive) "退出沉浸模式" else "进入沉浸模式", tint = colors.onSurface)
        }
        IconButton(onClick = onMenuClick) {
            Icon(Icons.Default.MoreHoriz, "菜单", tint = colors.onSurface)
        }
    }
}

/**
 * 消息气泡：对白为主体，动作以小字浅色显示在对白下方
 */
@Composable
private fun MessageBubble(
    message: Message,
    name: String,
    userAvatar: String?,
    onLongPress: () -> Unit,
    shouldStream: Boolean = false,
    streamText: String? = null,
    quote: Message? = null,
    onLocate: ((String) -> Unit)? = null
) {
    val isUser = message.role == MessageRole.USER
    val visualTheme = LocalVisualTheme.current
    val motion = auroraMotionEnabled()

    // 流式输出效果：仅正在流式传输的 AI 消息播放逐字动画，历史消息直接显示
    // 流式期间原始文本可能含 [动作: xxx]，先剥离动作只显示对白，避免动作混入内容
    val parsedStoredContent = remember(message.id, message.content, message.action) {
        if (!isUser && message.action.isNullOrBlank()) {
            MessageContentParser.parse(message.content)
        } else {
            null
        }
    }
    val parsedStreamContent = remember(message.id, streamText) {
        if (!isUser && !streamText.isNullOrBlank()) {
            MessageContentParser.parse(streamText)
        } else {
            null
        }
    }
    val actionText = message.action?.trim().orEmpty().ifBlank {
        parsedStreamContent?.action.orEmpty().ifBlank { parsedStoredContent?.action.orEmpty() }
    }
    val displayText = if (!isUser) {
        val raw = streamText?.let { parsedStreamContent?.dialogue ?: it }
            ?: parsedStoredContent?.dialogue
            ?: message.content
        if (motion && shouldStream && raw.length <= AuroraChatTokens.RevealMaxAnimatedChars) {
            rememberStreamingText(fullText = raw, streamKey = message.id).trim()
        } else raw.trim()
    } else {
        message.content.trim()
    }
    val visibleDialogue = when {
        displayText.isNotBlank() -> displayText
        !isUser && actionText.isNotBlank() -> "……"
        else -> ""
    }

    val colors = MaterialTheme.colorScheme
    val inset = if (LocalConfiguration.current.screenWidthDp < 360) 18.dp else 26.dp
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 10.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        val userBubble = if (isUser) {
            val fill = visualTheme.tokens.accent.copy(alpha = 0.09f).compositeOver(visualTheme.tokens.glass.compactFill)
            Modifier.clip(RoundedCornerShape(22.dp, 22.dp, 5.dp, 22.dp)).background(fill)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        } else Modifier
        val width = if (isUser) LocalConfiguration.current.screenWidthDp.dp * AuroraChatTokens.MessageWidthFraction else 560.dp
        Column(
            modifier = Modifier.weight(1f, fill = false).widthIn(max = minOf(560.dp, width))
                .bubbleLongPress(onLongPress).then(userBubble),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isUser) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatStar(Modifier.size(15.dp), visualTheme.tokens.accent)
                    Text(name, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (isUser && !message.imageUrl.isNullOrBlank()) MessageImage(message, motion)
            if (message.replyToId != null) {
                Text(quote?.let { "引用 · ${it.content.ifBlank { "图片" }}" } ?: "原消息不可用",
                    Modifier.clip(RoundedCornerShape(10.dp)).background(colors.onSurface.copy(alpha = 0.06f))
                        .clickable(enabled = quote != null && onLocate != null) { quote?.let { onLocate?.invoke(it.id) } }
                        .padding(10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (isUser) {
                if (visibleDialogue.isNotBlank()) MarkdownText(text = visibleDialogue, color = colors.onSurface)
            } else {
                val paragraphs = remember(visibleDialogue) { dialogueBubbles(visibleDialogue) }
                paragraphs.forEach { paragraph ->
                    Box(Modifier.clip(RoundedCornerShape(5.dp, 20.dp, 20.dp, 20.dp))
                        .background(visualTheme.tokens.glass.compactFill).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        MarkdownText(text = paragraph, color = colors.onSurface)
                    }
                }
            }
            if (!isUser && !shouldStream && actionText.isNotBlank()) {
                Text(actionText, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (message.importance > 80) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Star, "重要", Modifier.size(16.dp), visualTheme.tokens.status.importance)
                    Text("重要记忆", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
        if (isUser && !userAvatar.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            UserAvatar(avatarUrl = userAvatar, size = 34.dp)
        }
    }
}

@Composable
private fun MessageImage(message: Message, motion: Boolean) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AsyncImage(
            model = remember(context, message.imageUrl, motion) {
                coil.request.ImageRequest.Builder(context).data(message.imageUrl).crossfade(motion).build()
            },
            contentDescription = "用户发送的图片",
            modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )
        val analysis = message.imageAnalysis
        if (!analysis.isNullOrBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Default.Visibility, "图片理解", Modifier.size(16.dp).padding(top = 2.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(analysis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TypingIndicator() {
    val tint = LocalVisualTheme.current.tokens.accent
    val phase = if (auroraMotionEnabled()) {
        rememberInfiniteTransition(label = "typing").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "typingPhase"
        )
    } else null
    Row(Modifier.padding(horizontal = 26.dp, vertical = 16.dp).semantics { contentDescription = "正在思考" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChatStar(Modifier.size(15.dp), tint)
        repeat(3) { index ->
            val wave = if (phase == null) Modifier else Modifier.graphicsLayer {
                val crest = (1f + kotlin.math.sin((phase.value * 2f - index * 0.3f) * Math.PI).toFloat()) / 2f
                translationY = -3.dp.toPx() * crest
                alpha = 0.45f + crest * 0.55f
            }
            Box(Modifier.size(5.dp).then(wave).background(tint, CircleShape))
        }
    }
}

@Composable
internal fun ChatInputBar(
    message: String,
    onMessageChange: (String) -> Unit,
    onSend: () -> Unit,
    onImageClick: () -> Unit = {},
    onVoiceClick: () -> Unit = {},
    isSending: Boolean,
    allowSend: Boolean = !isSending,
    enabled: Boolean = true,
    showVoiceButton: Boolean = false,
    showImageButton: Boolean = true,
    selectedImageUri: Uri? = null,
    onClearImage: () -> Unit = {},
    isListening: Boolean = false,
    material: MaterialStyle = MaterialStyle.GLASS,
    immersive: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val visual = LocalVisualTheme.current
    val night = visual.tokens.backdrop.isDark
    val editing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val canSend = enabled && allowSend && (message.isNotBlank() || selectedImageUri != null)
    var focused by remember { mutableStateOf(false) }
    val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
    ComposerFrame(material, focused) {
        if (selectedImageUri != null) ImagePreview(imageUri = selectedImageUri, onClear = onClearImage)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            if (showImageButton || showVoiceButton) {
                Box {
                    var expanded by remember(enabled, showVoiceButton, showImageButton, isListening) { mutableStateOf(false) }
                    if (isListening) {
                        IconButton(onClick = onVoiceClick) { Icon(Icons.Default.Stop, "停止录音", tint = colors.error) }
                    } else {
                        IconButton(onClick = { expanded = true }, enabled = enabled) {
                            Icon(Icons.Default.Add, "更多输入方式")
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            if (showImageButton) {
                                DropdownMenuItem(text = { Text("选择图片") }, leadingIcon = { Icon(Icons.Default.Photo, null) },
                                    onClick = { expanded = false; onImageClick() })
                            }
                            if (showVoiceButton) {
                                DropdownMenuItem(text = { Text("语音输入") }, leadingIcon = { Icon(Icons.Default.Mic, null) },
                                    onClick = { expanded = false; onVoiceClick() })
                            }
                        }
                    }
                }
            }
            androidx.compose.foundation.text.BasicTextField(
                value = message,
                onValueChange = onMessageChange,
                enabled = enabled,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                    .heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = "输入消息" }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.onSurface),
                maxLines = when {
                    editing && lineHeight > 38.dp -> 1
                    editing || lineHeight > 38.dp -> 2
                    else -> 4
                },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (message.isEmpty()) {
                            val hint = when {
                                selectedImageUri != null -> "描述一下这张图片…"
                                immersive -> "说点什么…"
                                else -> "输入消息…"
                            }
                            Text(hint,
                                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    }
                }
            )
            val send = if (canSend) Modifier.pressableV5(onSend, isNight = night, outlineShape = CircleShape)
                else Modifier.clickable(enabled = false, role = Role.Button, onClick = onSend)
            Box(Modifier.size(48.dp).semantics { role = Role.Button }.clip(CircleShape).then(send)
                .background(colors.onSurface.copy(alpha = if (canSend) 1f else 0.72f)),
                contentAlignment = Alignment.Center) {
                Icon(if (isSending && !canSend) Icons.Default.HourglassTop else Icons.Default.ArrowUpward,
                    contentDescription = if (isSending && !canSend) "正在发送" else "发送",
                    tint = colors.surface,
                    modifier = Modifier.size(21.dp))
            }
        }
    }
}

@Composable
private fun ComposerFrame(material: MaterialStyle, focused: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalVisualTheme.current.tokens
    val shape = RoundedCornerShape(28.dp)
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    if (material == MaterialStyle.GLASS) {
        GlassSurface(modifier = modifier, shape = shape, contentPadding = PaddingValues(4.dp),
            borderOverride = if (focused) tokens.accent else null) {
            Column(content = content)
        }
    } else {
        Column(modifier.materialSurface(material, tokens.backdrop.isDark, shape).padding(4.dp), content = content)
    }
}

/** 消息长按操作菜单。 */
@Composable
private fun MessageActionsMenu(
    message: Message,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReply: () -> Unit,
    onPlay: () -> Unit,
    canRevise: Boolean,
    onEdit: () -> Unit,
    onGenerate: () -> Unit,
    onBranches: () -> Unit,
    onDelete: () -> Unit,
    onMarkImportant: () -> Unit,
    onProposeMemory: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddTag: () -> Unit,
    onShare: () -> Unit
) {
    val night = LocalVisualTheme.current.tokens.backdrop.isDark
    val colors = if (night) AuroraNight else AuroraDay

    V9PMDialogSurface(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 360.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 12.dp)) {
            Text("消息操作", modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                color = colors.ink, style = MaterialTheme.typography.titleMedium)
            Text(remember(message.timestamp) { formatTime(message.timestamp) }, Modifier.padding(horizontal = 14.dp),
                color = colors.inkMuted, style = MaterialTheme.typography.labelSmall)
            PopupActionRow(Icons.Default.Reply, "引用回复", onReply, colors.ink)
            if (message.role == MessageRole.ASSISTANT && message.content.isNotBlank()) {
                PopupActionRow(Icons.Default.VolumeUp, "朗读消息", onPlay, colors.ink)
            }
            if (canRevise && message.origin == "chat") {
                if (message.role == MessageRole.USER) PopupActionRow(Icons.Default.Edit, "编辑并重新发送", onEdit, colors.ink)
                else PopupActionRow(Icons.Default.Refresh, "重新生成", onGenerate, colors.ink)
                PopupActionRow(Icons.Default.AccountTree, "切换分支", onBranches, colors.ink)
            }
            PopupActionRow(Icons.Default.ContentCopy, "复制消息", onCopy, colors.ink)
            PopupActionRow(
                if (message.isFavorited) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                if (message.isFavorited) "取消收藏" else "收藏消息",
                onToggleFavorite,
                if (message.isFavorited) MaterialTheme.colorScheme.error else colors.ink,
            )
            if (message.role == MessageRole.USER && message.origin == "chat" && message.content.isNotBlank()) {
                PopupActionRow(Icons.Default.Inbox, "整理为记忆", onProposeMemory, colors.ink)
            }
            if (message.importance < 90) {
                PopupActionRow(Icons.Default.Star, "标记为重要", onMarkImportant, LocalVisualTheme.current.tokens.status.importance)
            }
            PopupActionRow(Icons.Default.Label, "添加标签", onAddTag, colors.ink)
            PopupActionRow(Icons.Default.Share, "分享消息", onShare, colors.ink)
            if (canRevise) PopupActionRow(Icons.Default.Delete, "删除消息", onDelete, MaterialTheme.colorScheme.error)
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("取消", color = colors.inkMuted)
            }
        }
    }
}

@Composable
private fun PopupActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = tint, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * 功能菜单：记忆树 / 数据统计 / 数据管理 / 收藏夹
 */
@Composable
private fun FunctionMenu(
    onOpenModels: () -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    onCall: () -> Unit,
    onVoice: () -> Unit,
    autoPlay: Boolean,
    onToggleAutoPlay: () -> Unit,
    onSearchClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onTraceClick: (() -> Unit)?,
    onStatsClick: () -> Unit,
    onDataClick: () -> Unit,
    onFavoritesClick: () -> Unit
) {
    val night = LocalVisualTheme.current.tokens.backdrop.isDark
    val colors = if (night) AuroraNight else AuroraDay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.TopEnd
    ) {
        GlassSurface(
            modifier = Modifier
                .safeDrawingPadding().padding(top = ChatStatusBarSpace + 56.dp, end = 12.dp, bottom = 8.dp)
                .widthIn(min = 210.dp, max = 280.dp),
            shape = smoothCorner(28.dp),
            contentPadding = PaddingValues(0.dp),
            useStrongFill = true,
            enableTouchFeedback = false
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
                Text(
                    "去看看",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                PopupActionRow(Icons.Default.Search, "搜索聊天记录", onSearchClick, colors.ink)
                PopupActionRow(Icons.Default.Download, "本地模型推荐与下载", onOpenModels, colors.ink)
                PopupActionRow(Icons.Default.Call, "语音通话", onCall, colors.ink)
                PopupActionRow(Icons.Default.RecordVoiceOver, "角色声音", onVoice, colors.ink)
                PopupActionRow(if (autoPlay) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    if (autoPlay) "关闭自动朗读" else "本次聊天自动朗读", onToggleAutoPlay, colors.ink)
                PopupActionRow(Icons.Default.Inbox, "要记住吗？", onReview, colors.ink)
                PopupActionRow(Icons.Default.AccountTree, "管理记忆", onMemoryClick, colors.ink)
                if (onTraceClick != null) PopupActionRow(Icons.Default.History, "为什么记得？", onTraceClick, colors.ink)
                PopupActionRow(Icons.Default.Favorite, "收藏夹", onFavoritesClick, colors.ink)
                PopupActionRow(Icons.Default.BarChart, "数据统计", onStatsClick, colors.ink)
                PopupActionRow(Icons.Default.Storage, "数据管理", onDataClick, colors.ink)
            }
        }
    }
}

private val chatTime = DateTimeFormatter.ofPattern("HH:mm")
private val chatDate = DateTimeFormatter.ofPattern("MM-dd  HH:mm")
private val chatFullDate = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm")

internal fun formatTime(timestamp: Long, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
    val date = Instant.ofEpochMilli(timestamp).atZone(zone)
    return when (date.toLocalDate()) {
        today -> "今天  ${chatTime.format(date)}"
        today.minusDays(1) -> "昨天  ${chatTime.format(date)}"
        else -> (if (today.year == date.year) chatDate else chatFullDate).format(date)
    }
}

/**
 * 图片预览组件（输入栏上方显示选中的图片）
 */
@Composable
private fun ImagePreview(
    imageUri: Uri,
    onClear: () -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AsyncImage(model = imageUri, contentDescription = "图片预览",
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text("已选择图片", style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("将通过视觉模型理解图片内容", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        V9PMIconButton(Icons.Default.Close, "取消选择", onClear, tint = MaterialTheme.colorScheme.error)
    }
}
