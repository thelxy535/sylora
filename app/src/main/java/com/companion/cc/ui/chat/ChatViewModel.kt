package com.companion.cc.ui.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.group.PublicActivityWindow
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.repository.ChatHistoryRepository
import com.companion.cc.domain.chat.ChatTurn
import com.companion.cc.domain.chat.privatePlaceQuestion
import com.companion.cc.domain.chat.requestHistory
import com.companion.cc.domain.model.CompleteMemoryContext
import java.util.UUID
import com.companion.cc.data.local.repository.MemoryCaptureResult
import com.companion.cc.data.local.repository.MemoryCaptureSettings
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.repository.MemorySourceWriter
import com.companion.cc.data.local.repository.ReflectionJobScheduler
import com.companion.cc.di.ApplicationScope
import com.companion.cc.domain.manager.*
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterSessionCaches
import com.companion.cc.domain.character.ResolvedCharacterPrompt
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.character.CompanionLife
import com.companion.cc.domain.character.EndocrineMode
import com.companion.cc.domain.character.PrivateEndocrine
import com.companion.cc.ui.chat.components.EndocrinePanelState
import com.companion.cc.domain.character.localBase
import com.companion.cc.domain.character.CompanionMindEngine
import com.companion.cc.domain.character.CompanionRhythmDefaults
import com.companion.cc.domain.character.ActivityConflict
import com.companion.cc.domain.character.RecentActivity
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.InnerStateTransition
import com.companion.cc.domain.character.SceneContinuityPolicy
import com.companion.cc.domain.character.ActionContinuityPolicy
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.message.ParsedMessageContent
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.EmotionalStateCodec
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.ChatError
import com.companion.cc.domain.model.VisionError
import com.companion.cc.domain.model.toChatError
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.usecase.*
import com.companion.cc.util.Logger
import com.companion.cc.util.NetworkMonitor
import com.companion.cc.util.NetworkState
import com.companion.cc.util.NotificationHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import javax.inject.Inject

data class MemoryRetrievalTraceReference(
    val userId: String,
    val companionId: String,
    val traceId: String
)

/** Narrow high-frequency state for the single assistant response currently streaming. */
data class ActiveStreamState(
    val assistantMessageId: String,
    val companionId: String,
    val text: String,
    val sequence: Long = 0L,
)

internal data class FailedDraft(val text: String, val image: String?, val isRevision: Boolean)

// Both inputs are oldest first. A substantive public update starts a new scope;
// only incidental photos after that boundary can straddle a private declaration.
private fun PublicActivityWindow.forPrivateTurn(
    history: List<Message>, user: String, character: String, now: Long
): RecentActivity {
    var state = anchor
    var index = 0
    var changed = false
    for (message in history) {
        val at = message.timestamp
        if (at <= anchor.updatedAt || at > now || message.role != MessageRole.ASSISTANT ||
            message.origin != "chat" || message.userId != user || message.companionId != character) continue
        val next = RecentActivity.fromParts(ParsedMessageContent(message.content, message.action), at) ?: continue
        while (index < photos.size && photos[index].updatedAt < at) state = state.advance(photos[index++])
        if (index < photos.size && photos[index].updatedAt == at) continue // public wins ties
        state = state.advance(next)
        changed = true
    }
    if (!changed) return latest
    while (index < photos.size) state = state.advance(photos[index++])
    return state
}

/**
 * 完整集成版 ChatViewModel
 *
 * 集成了所有新功能：
 * - 4层记忆系统
 * - 情感状态引擎
 * - 人格配置系统
 * - 语音交互系统
 */

@HiltViewModel

class ChatViewModel @Inject constructor(
    // 旧的依赖（保持兼容）
    private val getMessagesUseCase: GetMessagesUseCase,
    private val streamSendMessageUseCase: StreamSendMessageUseCase,
    private val detectEmotionUseCase: DetectEmotionUseCase,
    private val messageRepository: MessageRepository,
    private val history: ChatHistoryRepository,
    private val groups: com.companion.cc.data.group.GroupStore,
    private val physiology: com.companion.cc.data.character.PhysiologyHistory,
    private val memoryManagementUseCase: MemoryManagementUseCase,
    private val memoryRepository: MemoryRepository,
    private val captureSettings: MemoryCaptureSettings,
    private val memorySourceWriter: MemorySourceWriter,
    private val reflectionJobScheduler: ReflectionJobScheduler,

    // 新的依赖（新功能）
    private val memoryLayerManager: MemoryLayerManager,
    private val emotionalEngine: EmotionalEngine,
    private val personalityManager: PersonalityManager,
    private val contextManager: ContextManager,
    internal val voiceManager: VoiceManager,
    private val settingsManager: SettingsManager,
    private val networkMonitor: NetworkMonitor,
    private val onlineStatusManager: OnlineStatusManager,
    private val visionManager: VisionManager,  // 视觉感知层
    private val tagDao: com.companion.cc.data.local.dao.TagDao,  // 标签系统
    private val timeContextManager: TimeContextManager,  // 时间上下文管理器
    private val eventTracker: EventTracker,  // 事件追踪器
    private val customCharacterRepository: com.companion.cc.domain.repository.CustomCharacterRepository,  // 自定义角色仓库（保留兼容）

    // Task 6 新增：统一角色管理
    private val characterCatalog: CharacterCatalog,
    private val currentUserProvider: CurrentUserProvider,
    private val characterPromptResolver: CharacterPromptResolver,

    // 打字状态管理器
    private val typingStateManager: TypingStateManager,

    // V9PM 第 3 项：统一回复组装器（长期记忆 + 自我叙事 + 情绪指令）
    private val characterReplyAssembler: com.companion.cc.domain.character.CharacterReplyAssembler,
    private val innerStateRepository: InnerStateRepository,

    // 应用级别的 Scope（替代 GlobalScope）
    @ApplicationScope private val applicationScope: CoroutineScope,
    @ApplicationContext private val appContext: Context,
    private val clock: java.time.Clock = java.time.Clock.systemDefaultZone()
) : ViewModel() {

    private var characterJob: Job? = null
    private var historyJob: Job? = null
    private var searchJob: Job? = null
    private var revisionJob: Job? = null
    private var streamJob: Job? = null
    private var turn: ChatTurn? = null
    private val _failedDraft = MutableStateFlow<FailedDraft?>(null)
    internal val failedDraft = _failedDraft.asStateFlow()
    private val _window = MutableStateFlow<List<Message>?>(null)
    internal val window = _window.asStateFlow()
    private val _focusId = MutableStateFlow<String?>(null)
    internal val focusId = _focusId.asStateFlow()
    private val _canAppend = MutableStateFlow(false)
    internal val canAppend = _canAppend.asStateFlow()

    // 使用 CurrentUserProvider 提供的真实用户ID
    private val userIdFlow: StateFlow<String> = currentUserProvider.userId.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = "" // 空字符串作为初始值，实际值从 DataStore 加载
    )

    private suspend fun getUserId(): String = currentUserProvider.requireUserId()

    private suspend fun resolvePromptForRequest(
        userId: String,
        companionId: String
    ): ResolvedCharacterPrompt {
        val resolved = characterPromptResolver.resolve(companionId)
        personalityManager.cacheResolvedConfig(resolved.config)
        memoryLayerManager.invalidateCharacter(userId, companionId, clearMidTerm = false)
        return resolved
    }

    private fun upsertMessageInState(message: Message) {
        val currentMessages = _messages.value.toMutableList()
        val index = currentMessages.indexOfFirst { it.id == message.id }
        if (index >= 0) currentMessages[index] = message else currentMessages.add(message)
        _messages.value = currentMessages
    }

    private fun clearStream() {
        val id = _activeStream.value?.assistantMessageId
        if (id != null) _messages.value = _messages.value.filterNot { it.id == id && it.content.isEmpty() }
        _activeStream.value = null
        _latestStreamingMessageId.value = null
    }

    private val emotionLock = Mutex()

    // Opening a chat and retrying a request must not move the last interaction clock.
    private suspend fun updateEmotion(userId: String, companionId: String, incoming: Message? = null, request: ChatTurn? = null) = emotionLock.withLock {
        val key = "$userId:$companionId"
        val character = customCharacterRepository.getCharacterByIdForUser(companionId, userId)
        val temperament = character?.let { TemperamentProfile.fromPersonality(it.personality) } ?: TemperamentProfile.DEFAULT
        emotionalEngine.setTemperament(companionId, temperament)
        val saved = EmotionalStateCodec.decode(settingsManager.loadEmotionSnapshot(key))
        if (saved != null) emotionalEngine.setEmotionalState(userId, companionId, saved)
        val restored = emotionalEngine.applyTimeDecay(userId, companionId)
        val state = if (incoming == null) restored else {
            val next = emotionalEngine.nextState(restored, incoming.content, temperament)
            val savedMessage = incoming.copy(emotion = next.mood.name.lowercase())
            requireCurrent(requireNotNull(request))
            // A stop may race Room's return. Advance the retry cursor only alongside the write.
            withContext(NonCancellable) {
                messageRepository.saveMessage(savedMessage)
                request.saved(savedMessage)
            }
            requireCurrent(request)
            emotionalEngine.setEmotionalState(userId, companionId, next)
            settingsManager.saveEmotionSnapshot(key, EmotionalStateCodec.encode(next))
            upsertMessageInState(savedMessage)
            retainMemorySource(savedMessage)
            next
        }
        if (_currentCompanionId.value == companionId && userIdFlow.value == userId) {
            _emotionalState.value = state
            if (incoming == null) {
                val inner = innerStateRepository.load(userId, companionId)
                val interests = character?.behaviorRules?.topicPreferences
                    ?: personalityManager.getCompanionConfig(companionId)?.personality?.interests.orEmpty()
                if (_currentCompanionId.value == companionId && userIdFlow.value == userId) {
                    _life.value = CompanionLife(inner.relationshipStage,
                        character?.rhythm ?: CompanionRhythmDefaults.forCharacter(companionId), interests)
                }
            }
        }
        state
    }

    internal suspend fun proposeMemory(message: Message): MemoryCaptureResult {
        require(message.role == MessageRole.USER && message.origin == "chat" && message.userId == getUserId() &&
            message.companionId == _currentCompanionId.value && selectedRow(message.id) == message &&
            history.visible(message.userId, message.companionId, listOf(message.id)).singleOrNull() == message)
        val source = memorySourceWriter.retain(message)
        val preference = captureSettings.observe(message.userId, message.companionId).first()
        return memoryRepository.proposeFromMessage(source.scopeKey, source.id, preference)
    }

    private fun retainMemorySource(message: Message) {
        applicationScope.launch(Dispatchers.IO) {
            runCatching { memorySourceWriter.retain(message) }
                .onFailure { error ->
                    Logger.w("ChatViewModel", "Memory source retain failed: ${error.message}")
                }
        }
    }

    private fun enqueueReflectionJob(message: Message) {
        applicationScope.launch(Dispatchers.IO) {
            runCatching {
                val source = memorySourceWriter.retain(message)
                reflectionJobScheduler.enqueue(
                    scopeKey = source.scopeKey,
                    sourceCursor = source.id
                )
            }.onFailure { error ->
                Logger.w("ChatViewModel", "Reflection job enqueue failed: ${error.message}")
            }
        }
    }

    // ==================== 基础状态 ====================

    // V9PM 第 7 项：当前角色的语音音色（VoiceConfig），TTS 按角色朗读
    private val _characterVoice = MutableStateFlow<VoiceConfig?>(null)
    internal val characterVoice get() = _characterVoice.value

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    private var loadingCompanionId: String? = null
    private var messageObserver: Job? = null
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _sendState = MutableStateFlow<ChatSendState>(ChatSendState.Idle)
    val sendState: StateFlow<ChatSendState> = _sendState.asStateFlow()
    private var activeSendJob: Job? = null

    private val _error = MutableStateFlow<ChatError?>(null)
    val error: StateFlow<ChatError?> = _error.asStateFlow()

    private val _latestMemoryRetrievalTrace = MutableStateFlow<MemoryRetrievalTraceReference?>(null)
    val latestMemoryRetrievalTrace: StateFlow<MemoryRetrievalTraceReference?> =
        _latestMemoryRetrievalTrace.asStateFlow()


    // 网络状态
    val networkState: StateFlow<NetworkState> = networkMonitor.networkState.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NetworkState.Online
    )

    val isLocalModel: StateFlow<Boolean> = settingsManager.localModelIdFlow
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val usesLocalTestEndpoint: StateFlow<Boolean> = settingsManager.baseUrlFlow
        .map { baseUrl ->
            runCatching {
                val host = java.net.URI(baseUrl).host?.lowercase()
                host == "127.0.0.1" || host == "localhost"
            }.getOrDefault(false)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // 搜索状态
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Message>>(emptyList())
    val searchResults: StateFlow<List<Message>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    // ==================== 新功能状态 ====================

    // 情感状态
    private val _emotionalState = MutableStateFlow(EmotionalState.default())
    val emotionalState = _emotionalState.asStateFlow()
    private val _life = MutableStateFlow<CompanionLife?>(null)
    internal val life = _life.asStateFlow()

    // 对话统计
    private val _conversationStats = MutableStateFlow(ConversationStats())
    val conversationStats: StateFlow<ConversationStats> = _conversationStats.asStateFlow()

    // 正在回复的角色列表（使用全局持久化状态）
    val replyingCompanions: StateFlow<Set<String>> = typingStateManager.typingCharacters

    // 最新流式显示的消息 ID（只有这条消息需要播放逐字动画）
    private val _latestStreamingMessageId = MutableStateFlow<String?>(null)
    val latestStreamingMessageId: StateFlow<String?> = _latestStreamingMessageId.asStateFlow()

    private val _activeStream = MutableStateFlow<ActiveStreamState?>(null)
    val activeStream: StateFlow<ActiveStreamState?> = _activeStream.asStateFlow()

    // 头像状态
    val userAvatar: StateFlow<String?> = settingsManager.userAvatarFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // 当前伴侣头像（动态根据 companionId 获取）
    private val _currentCompanionId = MutableStateFlow<String?>(null)

    private fun bodyMinuteTicks() = flow { emit(Unit); while (true) { delay(60_000); emit(Unit) } }

    private fun panelMatches(user: String, id: String): Boolean {
        val card = _currentCharacter.value ?: return false
        return user.isNotBlank() && user == userIdFlow.value && _currentCompanionId.value == id &&
            card.id == id && (card !is ChatCharacter.Custom || card.userId == user)
    }

    // Kept separate from BodySnapshot: these opt-in values must not enter model prompts,
    // proactive messaging, group decisions, or character exports.
    internal fun observeEndocrinePanel(user: String, id: String): Flow<EndocrinePanelState> = flow {
        val off = EndocrinePanelState(EndocrineMode.OFF, emptyList())
        if (!panelMatches(user, id)) { emit(off); return@flow }
        val rhythm = characterPromptResolver.resolve(id).rhythm
        emitAll(combine(settingsManager.privatePanelPrefs(user, id), bodyMinuteTicks()) { setting, _ ->
            if (setting == null || !panelMatches(user, id)) off else {
                val now = clock.instant().atZone(clock.zone)
                val base = PrivateEndocrine.metrics(setting.mode, setting.anchor, now, rhythm)
                val recovery = if (base.isEmpty()) null else PrivateEndocrine.recoveryMetric(setting.recordedAt, now.toInstant().toEpochMilli())
                EndocrinePanelState(setting.mode, base + listOfNotNull(recovery), hasRecoveryRecord = setting.recordedAt != null)
            }
        })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    internal suspend fun selectEndocrineMode(user: String, id: String, mode: EndocrineMode): Boolean =
        panelMatches(user, id) && settingsManager.setPrivateEndocrine(user, id, mode, java.time.LocalDate.now(clock).toEpochDay())

    internal suspend fun setRecoveryRecord(user: String, id: String, record: Boolean): Boolean =
        panelMatches(user, id) && settingsManager.setRecoveryAt(user, id, if (record) clock.millis() else null)

    /** Cold: only observe Room and advance the simulation clock while the panel is visible. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeBodySnapshot(): Flow<com.companion.cc.domain.character.BodySnapshot?> =
        combine(userIdFlow, _currentCompanionId) { user, character -> user to character }
            .flatMapLatest { (user, character) ->
                if (user.isBlank() || character == null) flowOf(null) else {
                    combine(bodyMinuteTicks(), physiology.changes()) { _, _ -> Unit }.mapLatest {
                        try {
                            val profile = characterPromptResolver.resolve(character).bodyProfile("")
                            physiology.privateSnapshot(user, character, profile, clock.millis(), clock.zone)
                                .takeIf { userIdFlow.value == user && _currentCompanionId.value == character }
                        } catch (_: UnknownCharacterException) { null }
                          catch (_: android.database.sqlite.SQLiteException) { null }
                    }.onStart { emit(null) }
                }
            }.buffer(0).distinctUntilChanged().flowOn(Dispatchers.IO)
    @OptIn(ExperimentalCoroutinesApi::class)
    val companionAvatar: StateFlow<String?> = _currentCompanionId.flatMapLatest { companionId ->
        if (companionId != null) {
            settingsManager.getCompanionAvatarFlow(companionId)
        } else {
            flowOf(null)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // 语音状态
    val isListening: StateFlow<Boolean> = voiceManager.isListening

    // TTS 设置
    private val _autoPlayTTS = MutableStateFlow(false)
    val autoPlayTTS: StateFlow<Boolean> = _autoPlayTTS.asStateFlow()

    // ==================== 初始化 ====================

    // 当前角色信息
    private val _currentCharacterId = MutableStateFlow<String?>(null)
    private val _isCustomCharacter = MutableStateFlow(false)  // 保留但不再使用
    private val _customCharacterName = MutableStateFlow<String?>(null)
    val customCharacterName: StateFlow<String?> = _customCharacterName.asStateFlow()

    // Task 6 新增：统一的角色模型
    private val _currentCharacter = MutableStateFlow<ChatCharacter?>(null)
    val currentCharacter: StateFlow<ChatCharacter?> = _currentCharacter.asStateFlow()
    private val _characterMissing = MutableStateFlow(false)
    val characterMissing: StateFlow<Boolean> = _characterMissing.asStateFlow()

    internal val owner = userIdFlow

    init {
        voiceManager.initialize()
        viewModelScope.launch {
            userIdFlow.filter(String::isNotBlank).drop(1).collect {
                val character = _currentCharacterId.value
                resetSession()
                if (character != null) setCharacter(character)
            }
        }
    }

    private fun resetSession() {
        characterJob?.cancel()
        messageObserver?.cancel()
        revisionJob?.cancel()
        turn?.let {
            typingStateManager.stopTyping(it.character)
            onlineStatusManager.setOffline(it.character)
        }
        activeSendJob?.cancel()
        activeSendJob = null
        streamJob = null
        turn = null
        _failedDraft.value = null
        _isLoading.value = false
        _canAppend.value = false
        _sendState.value = ChatSendState.Idle
        clearStream()
        _error.value = null
        _latestMemoryRetrievalTrace.value = null
        _currentCharacter.value = null
        _customCharacterName.value = null
        _characterVoice.value = null
        _autoPlayTTS.value = false
        _messages.value = emptyList()
        _emotionalState.value = EmotionalState.default()
        _life.value = null
        _conversationStats.value = ConversationStats()
        clearSearch()
        showLatest()
    }

    /**
     * 设置当前角色（统一通过 CharacterCatalog 加载）
     * @param characterId 角色ID（内置或自定义）
     */
    fun setCharacter(characterId: String) {
        if (_currentCharacterId.value != null && _currentCharacterId.value != characterId) resetSession()
        characterJob?.cancel()
        _currentCharacterId.value = characterId
        _currentCompanionId.value = characterId
        _characterMissing.value = false

        // 加载角色的聊天历史
        loadMessages(characterId)

        // 通过 CharacterCatalog 加载角色信息
        characterJob = viewModelScope.launch {
            try {
                // V9PM：目录/解析重活移出主线程（首次进聊天必卡的根源），逻辑顺序不变
                val (userId, character, resolved) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val uid = getUserId()
                    val ch = characterCatalog.getCharacter(characterId)
                    val res = if (ch != null) characterPromptResolver.resolve(characterId) else null
                    Triple(uid, ch, res)
                }

                if (userId != getUserId() || _currentCharacterId.value != characterId) return@launch
                if (character != null) {
                    val config = resolved?.config
                    if (config != null) personalityManager.cacheResolvedConfig(config)
                    // 进聊天只需刷新人格/永久记忆；中期摘要不必每次重算。
                    memoryLayerManager.invalidateCharacter(userId, characterId, clearMidTerm = false)
                    _currentCharacter.value = character
                    _characterMissing.value = false

                    // 根据角色类型更新状态
                    when (character) {
                        is ChatCharacter.Custom -> {
                            _isCustomCharacter.value = true
                            _customCharacterName.value = character.name
                            // V9PM 第 7 项：加载角色音色配置，TTS 按角色朗读
                            _characterVoice.value = customCharacterRepository.getCharacterByIdForUser(characterId, userId)?.voiceConfig
                            Logger.d("ChatViewModel", "加载自定义角色成功: ${character.name}")
                        }
                        is ChatCharacter.BuiltIn -> {
                            _isCustomCharacter.value = false
                            _customCharacterName.value = null
                            _characterVoice.value = null
                            Logger.d("ChatViewModel", "加载内置角色: ${character.name}")
                        }
                    }
                } else {
                    Logger.w("ChatViewModel", "Character not found or access denied: $characterId")
                    _currentCharacter.value = null
                    _currentCharacterId.value = null
                    _currentCompanionId.value = null
                    _characterMissing.value = true
                    _error.value = ChatError.CharacterNotFound
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnknownCharacterException) {
                Logger.w("ChatViewModel", "Character prompt not found: $characterId")
                _currentCharacter.value = null
                _currentCharacterId.value = null
                _currentCompanionId.value = null
                _characterMissing.value = true
                _error.value = ChatError.CharacterNotFound
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "Failed to load character", e)
                _error.value = e.toChatError()
            }
        }
    }

    /**
     * 向后兼容方法（保留但标记为 Deprecated）
     */
    @Deprecated("Use setCharacter(characterId) instead", ReplaceWith("setCharacter(characterId)"))
    fun setCharacter(characterId: String, isCustomCharacter: Boolean) {
        setCharacter(characterId)
    }

    // ==================== 草稿功能 ====================

    private fun draftKey(companionId: String) = CharacterSessionCaches.messageKey(userIdFlow.value, companionId)

    fun saveDraft(companionId: String, text: String) {
        if (userIdFlow.value.isBlank()) return
        if (text.isEmpty()) clearDraft(companionId) else CharacterSessionCaches.saveDraft(draftKey(companionId), text)
    }

    fun getDraft(companionId: String): String = CharacterSessionCaches.draft(draftKey(companionId))

    fun clearDraft(companionId: String) = CharacterSessionCaches.clearDraft(draftKey(companionId))

    fun stopSending() {
        if (turn?.committing != true) activeSendJob?.cancel()
    }

    fun retryLastMessage() {
        val failed = turn ?: return
        if (_failedDraft.value == null || activeSendJob != null || failed.user != userIdFlow.value ||
            _currentCompanionId.value?.let { it != failed.character } == true) return
        startTurn(failed)
    }

    fun discardFailure() {
        if (activeSendJob != null) return
        turn = null
        _failedDraft.value = null
        _sendState.value = ChatSendState.Idle
        clearError()
    }

    fun clearError() { _error.value = null }

    fun searchMessages(query: String, companionId: String? = _currentCompanionId.value, more: Boolean = false) {
        searchJob?.cancel()
        val user = userIdFlow.value
        _searchQuery.value = query
        if (!more) {
            _searchResults.value = emptyList()
            _hasMoreResults.value = false
        }
        _isSearching.value = false
        if (query.isBlank() || user.isBlank() || companionId == null || companionId != _currentCompanionId.value) return
        _isSearching.value = true
        searchJob = viewModelScope.launch {
            try {
                if (!more) delay(220)
                val results = history.search(user, companionId, query.trim(), _searchResults.value.size, 41)
                ensureActive()
                _searchResults.value = (_searchResults.value + results.take(40)).distinctBy { it.id }
                _hasMoreResults.value = results.size > 40
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = ChatError.LocalStorageError("搜索失败")
            } finally {
                if (isActive) _isSearching.value = false
            }
        }
    }

    private val _hasMoreResults = MutableStateFlow(false)
    internal val hasMoreResults = _hasMoreResults.asStateFlow()

    fun clearSearch() {
        searchJob?.cancel()
        _searchQuery.value = ""
        _searchResults.value = emptyList()
        _isSearching.value = false
        _hasMoreResults.value = false
    }

    fun showLatest() {
        historyJob?.cancel()
        _window.value = null
        _focusId.value = null
    }

    fun locate(id: String) {
        val user = userIdFlow.value
        val character = _currentCompanionId.value ?: return
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            try {
                val rows = history.around(user, character, id)
                ensureActive()
                if (rows.isEmpty()) {
                    _error.value = ChatError.ConfigError("原消息不在当前对话中")
                } else {
                    _window.value = rows
                    _focusId.value = id
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = ChatError.LocalStorageError("无法定位消息")
            }
        }
    }

    internal suspend fun quotes(rows: List<Message>): Map<String, Message> {
        val character = _currentCompanionId.value ?: return emptyMap()
        val user = userIdFlow.value
        val ids = rows.mapNotNull { it.replyToId }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return history.visible(user, character, ids).associateBy { it.id }
    }

    internal suspend fun alternatives(row: Message): List<Message> {
        if (row.userId != getUserId() || row.companionId != _currentCompanionId.value) return emptyList()
        return history.alternatives(row)
    }

    // ==================== 加载消息 ====================

    fun loadMessages(companionId: String) {
        if (loadingCompanionId == companionId && messageObserver?.isActive == true) return
        _currentCompanionId.value = companionId
        messageObserver?.cancel()
        loadingCompanionId = companionId
        _messages.value = emptyList()
        _life.value = null
        _emotionalState.value = EmotionalState.default()
        messageObserver = viewModelScope.launch {
            try {
                val userId = getUserId()
                contextManager.setCurrentSession(userId, companionId)
                try {
                    updateEmotion(userId, companionId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w("ChatViewModel", "恢复角色状态失败", e)
                }

                // Room Flow 自动监听数据库变化，无需轮询
                var lastMarkedReadAt = 0L
                getMessagesUseCase(userId, companionId).collect { messageList ->
                    if (userId != userIdFlow.value || companionId != _currentCompanionId.value) return@collect
                    val stream = _activeStream.value
                    val placeholder = stream?.let { active -> _messages.value.lastOrNull { it.id == active.assistantMessageId } }
                    _messages.value = if (placeholder != null && messageList.none { it.id == placeholder.id }) {
                        messageList + placeholder
                    } else messageList

                    // 进入聊天后同步已读游标，覆盖首页点击和异步回复之间的竞态。
                    val latestTimestamp = messageList.lastOrNull()?.timestamp ?: 0L
                    if (latestTimestamp > lastMarkedReadAt) {
                        settingsManager.saveConversationReadAt(userId, companionId, latestTimestamp)
                        lastMarkedReadAt = latestTimestamp
                    }

                    // 更新对话统计
                    updateConversationStats(companionId, messageList)
                }
            } catch (e: CancellationException) {
                // 协程取消是正常的（用户退出页面），不记录为错误
                throw e
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "加载消息失败", e)
                _error.value = e.toChatError()
            }
        }
    }

    fun sendMessage(companionId: String, content: String, replyToId: String? = null): Boolean =
        submit(companionId, content, null, replyToId)

    fun sendMessageWithImage(companionId: String, text: String, imageUri: Uri, replyToId: String? = null): Boolean =
        submit(companionId, text, imageUri, replyToId)

    private fun submit(character: String, text: String, image: Uri?, replyTo: String?): Boolean {
        val user = userIdFlow.value
        if (user.isBlank() || text.isBlank() && image == null || _characterMissing.value || _failedDraft.value != null ||
            activeSendJob?.isActive == false ||
            _currentCompanionId.value?.let { it != character } == true || revisionJob?.isActive == true) return false
        if (_currentCharacterId.value != null && _currentCharacter.value == null) return false
        val request = turn ?: ChatTurn(user, character)
        if (!request.accepts(user, character) || image != null && request.size > 0) return false
        val previous = if (request.size > 0) request.last else _messages.value.lastOrNull()
        val now = maxOf(clock.millis(), (previous?.timestamp ?: 0) + 1)
        request.append(Message(
            id = "${now}_${UUID.randomUUID()}_user", userId = user, companionId = character,
            role = MessageRole.USER, content = text, timestamp = now, imageUrl = image?.toString(),
            replyToId = replyTo ?: previous?.takeIf { it.origin == "proactive" }?.id
        ))
        showLatest()
        if (activeSendJob == null) startTurn(request) else {
            // Cancel only speculative model work. Never cancel a user write or replay a committed input.
            streamJob?.cancel()
            clearStream()
            _sendState.value = ChatSendState.Sending(character)
        }
        return true
    }

    private suspend fun requireCurrent(request: ChatTurn) {
        currentCoroutineContext().ensureActive()
        if (turn !== request || request.user != getUserId() ||
            _currentCompanionId.value?.let { it != request.character } == true) throw CancellationException("对话已切换")
    }

    private fun startTurn(request: ChatTurn) {
        val character = request.character
        turn = request
        request.committing = false
        _failedDraft.value = null
        _isLoading.value = true
        _canAppend.value = request.anchor == null
        _error.value = null
        _latestMemoryRetrievalTrace.value = null
        _sendState.value = ChatSendState.Sending(character)
        // Application scope preserves a reply when navigating back. Identity changes still cancel it.
        // Install the job and cancellation handler before the caller can tap Stop.
        applicationScope.launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
            activeSendJob = coroutineContext.job
            val parent = this
            val identity = launch {
                currentUserProvider.userId.firstOrNull { it != request.user }?.let { parent.cancel() }
            }
            typingStateManager.startTyping(character)
            onlineStatusManager.setOnline(character)
            try {
                requireCurrent(request)
                val selectedImage = request.snapshot().firstOrNull()?.imageUrl
                if (request.anchor == null && selectedImage != null && settingsManager.localModelIdFlow.first() != null) {
                    _error.value = ChatError.ConfigError("本机模型仅支持文字，图片未发送。")
                    _sendState.value = ChatSendState.Idle
                    retainFailure(request)
                    return@launch
                }
                val resolved = resolvePromptForRequest(request.user, character)
                processTurn(request, resolved)
                if (turn === request) {
                    _sendState.value = ChatSendState.Idle
                    turn = null
                }
            } catch (e: CancellationException) {
                if (turn === request) {
                    _sendState.value = ChatSendState.Cancelled(character, _activeStream.value?.text.orEmpty())
                    retainFailure(request)
                }
                throw e
            } catch (e: Exception) {
                if (turn === request) {
                    val error = when (e) {
                        is EmptyReply -> ChatError.UnknownError("Empty response", "没有收到有效回复，请重试")
                        is ActivityConflict -> ChatError.UnknownError("Activity conflict", requireNotNull(e.message))
                        else -> e.toChatError()
                    }
                    if (e !is EmptyReply || _error.value == null) _error.value = error
                    _sendState.value = ChatSendState.RetryableFailure(character, _activeStream.value?.text.orEmpty(), error.message)
                    retainFailure(request)
                }
            } finally {
                identity.cancel()
                if (activeSendJob === coroutineContext.job) {
                    clearStream()
                    _isLoading.value = false
                    _canAppend.value = false
                    activeSendJob = null
                    streamJob = null
                    typingStateManager.stopTyping(character)
                    onlineStatusManager.setOffline(character)
                }
            }
        }
    }

    private fun retainFailure(request: ChatTurn) {
        request.committing = false
        _failedDraft.value = FailedDraft(request.text, request.snapshot().firstOrNull()?.imageUrl, request.anchor != null)
    }

    private class EmptyReply : Exception()

    private suspend fun processTurn(request: ChatTurn, resolved: ResolvedCharacterPrompt) = supervisorScope {
        val user = request.user
        val character = request.character
        val anchor = request.anchor
        val expectedLast = if (anchor != null) messageRepository.getLatestMessagesOnce(user, character, 1).single().id else null
        val prior = if (anchor != null) history.before(anchor, 100) else emptyList()
        if (anchor?.role == MessageRole.ASSISTANT && request.size == 0) {
            val prompts = prior.takeLastWhile { it.role == MessageRole.USER }
            check(prompts.isNotEmpty()) { "没有找到对应的提问" }
            prompts.forEach(request::append)
        }
        var imageAnalysis: String? = null
        val image = request.snapshot().firstOrNull()?.imageUrl
        if (image != null && anchor == null) {
            check(settingsManager.localModelIdFlow.first() == null) { "本机模型不发送图片" }
            val input = request.snapshot().first()
            val recent = messageRepository.getLatestMessagesOnce(user, character, 4).filterNot { it.id == input.id }.takeLast(3)
            requireCurrent(request)
            imageAnalysis = try {
                visionManager.analyzeImage(Uri.parse(image), input.content, recent.map { it.content }, character).toNaturalLanguage()
            } catch (_: VisionError) {
                null
            }
            check(settingsManager.localModelIdFlow.first() == null) { "对话模型已切换，已停止图片消息。" }
        }
        while (true) {
            requireCurrent(request)
            if (anchor == null) {
                while (request.pending != null) {
                    var input = requireNotNull(request.pending)
                    if (input.imageUrl != null) input = input.copy(imageAnalysis = imageAnalysis)
                    if (request.persisted == 0 && input.replyToId == null) {
                        val latest = messageRepository.getLatestMessagesOnce(user, character, 1).lastOrNull()
                        if (latest?.origin == "proactive") input = input.copy(replyToId = latest.id)
                    }
                    updateEmotion(user, character, input, request)
                    contextManager.setCurrentSession(user, character)
                    contextManager.addMessage(input.content, MessageRole.USER)
                    eventTracker.trackEvent(user, character, if (input.imageUrl == null)
                        com.companion.cc.domain.model.EventType.MESSAGE_SENT else com.companion.cc.domain.model.EventType.MESSAGE_WITH_IMAGE,
                        metadata = mapOf("contentLength" to input.content.length.toString()))
                }
                delay(380)
                if (request.pending != null) continue
            }
            requireCurrent(request)
            val inputs = request.snapshot().let { rows ->
                if (imageAnalysis == null || rows.first().imageAnalysis == imageAnalysis) rows
                else listOf(rows.first().copy(imageAnalysis = imageAnalysis)) + rows.drop(1)
            }
            val generation = async(start = CoroutineStart.LAZY) { generate(request, inputs, prior, resolved) }
            streamJob = generation
            val raw = try {
                generation.await()
            } catch (cancelled: CancellationException) {
                ensureActive()
                if (request.size != inputs.size) continue else throw cancelled
            }
            requireCurrent(request)
            if (request.size != inputs.size) continue
            request.committing = true
            _canAppend.value = false
            val parsed = parseMessageContent(personalityManager.adjustResponse(raw, character))
            if (parsed.dialogue.isBlank()) throw EmptyReply()
            val previous = if (anchor == null) innerStateRepository.load(user, character).recentAction else ""
            val message = Message(
                id = requireNotNull(_activeStream.value).assistantMessageId, userId = user, companionId = character,
                role = MessageRole.ASSISTANT, content = parsed.dialogue,
                timestamp = maxOf(clock.millis(), request.last.timestamp + 1, (anchor?.timestamp ?: 0) + 1),
                action = ActionContinuityPolicy.accept(parsed.action, previous)
            )
            requireCurrent(request)
            if (anchor != null) {
                val replacement = if (anchor.role == MessageRole.USER) inputs + message else listOf(message)
                withContext(NonCancellable) {
                    history.replace(anchor, requireNotNull(expectedLast), replacement)
                    try {
                        invalidateHistory(user, character)
                    } catch (e: Exception) {
                        Logger.w("ChatViewModel", "分支已保存，无法刷新角色状态", e)
                    }
                }
                if (turn === request) {
                    clearSearch()
                    showLatest()
                    _messages.value = (prior + replacement).takeLast(50)
                }
                if (anchor.role == MessageRole.USER) retainMemorySource(request.last)
            } else {
                messageRepository.saveMessage(message)
                if (turn === request) upsertMessageInState(message)
            }
            // Persistence is the commit point; notification/TTS/metrics failures are never a send retry.
            if (turn === request) clearStream()
            try {
                requireCurrent(request)
                if (turn === request) voiceManager.onReply(message, characterVoice, _autoPlayTTS.value)
                rememberConversationThread(user, character, request.text, message.content, message.action, parsed.scene)
                enqueueReflectionJob(message)
                requireCurrent(request)
                updateConversationStats(character, _messages.value)
                timeContextManager.recordInteraction(user, character, "${user}_${character}_${message.timestamp}")
                if (!settingsManager.isConversationMuted(user, character)) {
                    requireCurrent(request)
                    NotificationHelper.sendIncomingReplyNotification(appContext, settingsManager, _currentCharacter.value?.name ?: "弦曜", message.content, character)
                }
            } catch (e: Exception) {
                if (e !is CancellationException) Logger.w("ChatViewModel", "回复已保存，未能完成附加处理", e)
            }
            break
        }
    }

    private suspend fun generate(request: ChatTurn, inputs: List<Message>, prior: List<Message>, resolved: ResolvedCharacterPrompt): String {
        val user = request.user
        val character = request.character
        val local = settingsManager.localModelIdFlow.first() != null
        val query = request.text
        val revision = request.anchor != null
        _latestMemoryRetrievalTrace.value = null
        // A revision is speculative: the old suffix is still in Room until a complete reply exists.
        val isolated = revision || history.hasDetachedEvidence(user, character)
        val memory = if (isolated) CompleteMemoryContext(emptyList(), emptyList(), emptyList())
            else memoryLayerManager.getMemoryContext(user, character)
        val base = when {
            local -> resolved.localBase(memory)
            isolated -> resolved.config.prompts.system
            else -> personalityManager.generateSystemPrompt(character, user, memory.copy(shortTerm = emptyList()))
        }
        val privateHistory = if (revision) prior else messageRepository.getLatestMessagesOnce(user, character, 100)
        val now = clock.millis()
        val groupActivity = if (isolated) null else try {
            groups.recentActivity(user, character, now)?.forPrivateTurn(privateHistory, user, character, now)
        } catch (_: android.database.sqlite.SQLiteException) {
            currentCoroutineContext().ensureActive()
            null
        }
        val prompt = if (isolated) base else characterReplyAssembler.assemble(
            baseSystem = base, userId = user, companionId = character, query = query, local = local, groupActivity = groupActivity,
            publicPlaceQuery = privatePlaceQuestion(privateHistory, inputs, now),
            onTrace = { id -> if (turn === request && request.size == inputs.size) {
                _latestMemoryRetrievalTrace.value = MemoryRetrievalTraceReference(user, character, id)
            } },
            onRetrievalError = { cause ->
                if (turn === request && request.size == inputs.size) _error.value = ChatError.UnknownError(
                    "Memory retrieval unavailable: ${cause.message}", "长期记忆暂不可用，本次回复未使用长期记忆", false)
            }
        )
        val bodyCue = physiology.privateCue(user, character, resolved.bodyProfile(query), now, clock.zone, request.anchor, isolated)
        val relevant = if (revision || query.isBlank()) emptyList() else messageRepository.searchMessagesOnce(user, character, query)
        val recent = if (revision) prior else privateHistory +
            messageRepository.getProactiveMessagesOnce(user, character) + relevant
        val targetIds = inputs.mapNotNull { it.replyToId }.distinct()
        val targets = if (targetIds.isEmpty()) emptyList() else history.visible(user, character, targetIds).filter {
            val anchor = request.anchor
            anchor == null || it.timestamp < anchor.timestamp || it.timestamp == anchor.timestamp && it.id < anchor.id
        }
        val shared = if (isolated) "" else try {
            groups.privateMemories(user, character)
        } catch (_: android.database.sqlite.SQLiteException) {
            currentCoroutineContext().ensureActive()
            if (turn === request && request.size == inputs.size) _error.value = ChatError.UnknownError(
                "Group memory unavailable", "群聊记忆暂不可用，本次回复未引用共同记忆", false)
            ""
        }
        val context = requestHistory(recent, inputs, targets, relevant.mapTo(hashSetOf()) { it.id }, shared)
        val params = resolved.config.apiParameters.let {
            ApiParameters(temperature = it.temperature.toDouble(), topP = it.topP.toDouble(),
                frequencyPenalty = it.frequencyPenalty.toDouble(), presencePenalty = it.presencePenalty.toDouble(), maxTokens = it.maxTokens)
        }
        requireCurrent(request)
        val id = "${clock.millis()}_${UUID.randomUUID()}_assistant"
        _latestStreamingMessageId.value = id
        _activeStream.value = ActiveStreamState(id, character, "")
        upsertMessageInState(Message(id, user, character, MessageRole.ASSISTANT, "", clock.millis()))
        val response = StringBuilder()
        val source = streamSendMessageUseCase(
            "$prompt\n$bodyCue\n需要分段时按自然语意换行，不要编号或重复称呼。", context, params, user, character
        )
        RecentActivity.checkedReply(groupActivity, clock.millis(), source).collect { chunk ->
            currentCoroutineContext().ensureActive()
            if (chunk.isNotEmpty()) {
                response.append(chunk)
                val text = response.toString()
                _activeStream.value = ActiveStreamState(id, character, text, response.length.toLong())
                _sendState.value = ChatSendState.Streaming(character, text)
            }
        }
        if (response.isBlank()) throw EmptyReply()
        return response.toString()
    }

    // ==================== 语音功能 ====================

    fun setAutoPlayTTS(enabled: Boolean) {
        _autoPlayTTS.value = enabled
    }

    // ==================== 消息内容解析 ====================

    /**
     * 解析消息内容，提取对白和动作（对所有角色通用）
     *
     * 支持两种格式：
     * 1. 标准格式：对白内容\n\n[动作: 动作描述]
     * 2. 兜底格式：（动作）对白 —— 兼容模型沿用的括号写法
     */
    private fun parseMessageContent(content: String): com.companion.cc.domain.message.ParsedMessageContent {
        val parsed = MessageContentParser.parse(content)
        return parsed.copy(dialogue = cleanDialogue(parsed.dialogue))
    }

    /**
     * 清理对白文本：
     * 1. 合并因移除动作标记而断开的引号段（"段1""段2" → 段1 段2）
     * 2. 剥离包裹整句的中英文引号（气泡本身就是说的话，不需要引号）
     */
    private fun cleanDialogue(raw: String): String {
        var text = raw.trim()

        // 相邻的 闭引号+开引号 是被拆开的两段话，用空格衔接
        text = text.replace("\"\\s*\"".toRegex(), " ")
        text = text.replace("”\\s*“".toRegex(), " ")

        // 反复剥离包裹整句的成对引号（内部还有同类引号时不剥离，避免误伤）
        val quotePairs = listOf('"' to '"', '“' to '”', '\'' to '\'', '‘' to '’')
        var changed = true
        while (changed && text.length >= 2) {
            changed = false
            for ((open, close) in quotePairs) {
                if (text.first() == open && text.last() == close) {
                    val inner = text.substring(1, text.length - 1)
                    if (!inner.contains(open) && !inner.contains(close)) {
                        text = inner.trim()
                        changed = true
                    }
                }
            }
        }
        return text
    }

    // ==================== 消息管理 ====================

    /**
     * 删除消息
     */
    fun deleteMessage(messageId: String) {
        val row = selectedRow(messageId) ?: return
        if (turn != null || revisionJob?.isActive == true) return
        revisionJob = viewModelScope.launch {
            try {
                if (history.alternatives(row).isNotEmpty()) {
                    _error.value = ChatError.ConfigError("此消息连接其他分支，无法单独删除")
                    return@launch
                }
                check(row.userId == getUserId())
                messageRepository.deleteMessage(messageId)
                _messages.value = _messages.value.filterNot { it.id == messageId }
                if (_focusId.value == messageId) showLatest()
                else _window.value = _window.value?.filterNot { it.id == messageId }
                clearSearch()
                invalidateHistory(row.userId, row.companionId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _error.value = ChatError.LocalStorageError("无法完成消息删除或刷新上下文")
            }
        }
    }

    fun updateMessageImportance(messageId: String, importance: Int) {
        val row = selectedRow(messageId) ?: return
        changeMetadata(row.copy(importance = importance)) { messageRepository.updateMessageImportance(messageId, importance) }
    }

    fun toggleMessageFavorite(messageId: String) {
        val row = selectedRow(messageId) ?: return
        changeMetadata(row.copy(isFavorited = !row.isFavorited)) { messageRepository.toggleMessageFavorite(messageId, !row.isFavorited) }
    }

    private fun changeMetadata(row: Message, write: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                if (getUserId() != row.userId) return@launch
                write()
                if (selectedRow(row.id) == null) return@launch
                _window.value = _window.value?.map { if (it.id == row.id) row else it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _error.value = ChatError.LocalStorageError("消息状态更新失败")
            }
        }
    }

    private suspend fun invalidateHistory(user: String, character: String) {
        if (userIdFlow.value == user && _currentCompanionId.value == character) _latestMemoryRetrievalTrace.value = null
        memoryLayerManager.invalidateCharacter(user, character, clearMidTerm = true)
        contextManager.reset(user, character)
        innerStateRepository.save(user, character, InnerState(relationshipStage = "初识"))
        emotionalEngine.resetEmotionalState(user, character)
        val state = EmotionalState.default()
        settingsManager.saveEmotionSnapshot("$user:$character", EmotionalStateCodec.encode(state))
        if (userIdFlow.value == user && _currentCompanionId.value == character) {
            _emotionalState.value = state
            _life.value = _life.value?.copy(stage = "初识")
        }
    }

    private fun selectedRow(id: String) = (_window.value ?: _messages.value).find {
        it.id == id && it.userId == userIdFlow.value && it.companionId == _currentCompanionId.value
    }

    fun editMessage(messageId: String, newContent: String, companionId: String): Boolean {
        val row = selectedRow(messageId) ?: return false
        if (row.role != MessageRole.USER || row.companionId != companionId || row.origin != "chat" ||
            newContent.isBlank() || turn != null || revisionJob?.isActive == true) return false
        val now = maxOf(clock.millis(), row.timestamp + 1)
        val request = ChatTurn(row.userId, companionId, row)
        request.append(row.copy(id = "${now}_${UUID.randomUUID()}_user", content = newContent,
            timestamp = now, createdAt = now, emotion = null, isFavorited = false, importance = 50))
        showLatest()
        startTurn(request)
        return true
    }

    fun regenerate(id: String) {
        val row = selectedRow(id) ?: return
        if (row.role == MessageRole.ASSISTANT && row.origin == "chat" && turn == null && revisionJob?.isActive != true) {
            showLatest()
            startTurn(ChatTurn(row.userId, row.companionId, row))
        }
    }

    fun switchBranch(id: String, alternative: String) {
        val row = selectedRow(id) ?: return
        if (turn != null || revisionJob?.isActive == true) return
        revisionJob = viewModelScope.launch {
            try {
                val last = _messages.value.last().id
                check(row.userId == getUserId())
                withContext(NonCancellable) {
                    history.switch(row, last, alternative)
                    invalidateHistory(row.userId, row.companionId)
                }
                ensureActive()
                clearSearch()
                showLatest()
                locate(alternative)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = ChatError.LocalStorageError("对话已变化，请重新选择分支")
            }
        }
    }

    private fun updateConversationStats(companionId: String, messages: List<Message>) {
        val userMessages = messages.count { it.role == MessageRole.USER }
        val assistantMessages = messages.count { it.role == MessageRole.ASSISTANT }
        val rounds = minOf(userMessages, assistantMessages)

        val topics = contextManager.currentTopics.value

        // 从人格配置获取主要特质
        val topTraits = personalityManager.getCompanionConfig(companionId)?.personality?.coreTraits?.take(5) ?: emptyList()

        val emotionSum = messages.mapNotNull { msg ->
            when (msg.emotion?.lowercase()) {
                "happy", "excited" -> 1f
                "sad", "anxious" -> -1f
                else -> 0f
            }
        }.sum()

        val emotionalScore = if (messages.isNotEmpty()) emotionSum / messages.size else 0f

        _conversationStats.value = ConversationStats(
            totalMessages = messages.size,
            conversationRounds = rounds,
            currentTopics = topics,
            topTraits = topTraits,
            sessionStartTime = messages.firstOrNull()?.timestamp ?: clock.millis(),
            emotionalScore = emotionalScore
        )
    }

    /**
     * 获取情感历史时间线数据
     * 从消息记录中提取情感状态变化
     */
    suspend fun getEmotionalTimeline(companionId: String): List<com.companion.cc.ui.chat.components.EmotionalTimelinePoint> {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                val messages = messageRepository.getLatestMessagesOnce(userId, companionId, limit = 100)
                messages.asReversed().asSequence().mapNotNull { message ->
                    val name = message.emotion?.substringBefore(',') ?: return@mapNotNull null
                    val mood = com.companion.cc.domain.model.Mood.entries.firstOrNull { it.name.equals(name, true) }
                        ?: return@mapNotNull null
                    com.companion.cc.ui.chat.components.EmotionalTimelinePoint(message.timestamp, mood)
                }.take(10).toList().asReversed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "获取情感历史失败", e)
                emptyList()
            }
        }
    }

    // ==================== 标签系统 ====================

    /**
     * 获取收藏的消息
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun getFavoriteMessages(companionId: String): Flow<List<Message>> {
        return userIdFlow.flatMapLatest { userId ->
            if (userId.isEmpty()) {
                flowOf(emptyList())
            } else {
                messageRepository.getFavoritedMessages(userId)
                    .map { messages -> messages.filter { it.companionId == companionId } }
            }
        }
    }

    /**
     * 切换消息收藏状态
     */
    fun toggleFavorite(messageId: String, isFavorited: Boolean) {
        viewModelScope.launch {
            try {
                messageRepository.toggleMessageFavorite(messageId, isFavorited)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "切换收藏状态失败", e)
            }
        }
    }

    /**
     * 获取用户的所有标签
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun getUserTags(): Flow<List<com.companion.cc.data.local.entity.TagEntity>> {
        return userIdFlow.flatMapLatest { userId ->
            if (userId.isEmpty()) {
                flowOf(emptyList())
            } else {
                tagDao.getTags(userId)
            }
        }
    }

    /**
     * 获取消息的标签
     */
    fun getMessageTags(messageId: String): Flow<List<com.companion.cc.data.local.entity.TagEntity>> {
        return tagDao.getMessageTags(messageId)
    }

    /**
     * 创建新标签
     */
    fun createTag(name: String, color: String) {
        viewModelScope.launch {
            try {
                val userId = getUserId()
                val tag = com.companion.cc.data.local.entity.TagEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    userId = userId,
                    name = name,
                    color = color,
                    createdAt = clock.millis()
                )
                tagDao.insertTag(tag)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "创建标签失败", e)
            }
        }
    }

    /**
     * 删除标签
     */
    fun deleteTag(tag: com.companion.cc.data.local.entity.TagEntity) {
        viewModelScope.launch {
            try {
                tagDao.deleteTag(tag)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "删除标签失败", e)
            }
        }
    }

    /**
     * 为消息添加标签
     */
    fun addTagToMessage(messageId: String, tagId: String) {
        viewModelScope.launch {
            try {
                val messageTag = com.companion.cc.data.local.entity.MessageTagEntity(
                    messageId = messageId,
                    tagId = tagId,
                    createdAt = clock.millis()
                )
                tagDao.addTagToMessage(messageTag)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "添加标签失败", e)
            }
        }
    }

    /**
     * 从消息移除标签
     */
    fun removeTagFromMessage(messageId: String, tagId: String) {
        viewModelScope.launch {
            try {
                tagDao.removeTagFromMessage(messageId, tagId)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "移除标签失败", e)
            }
        }
    }

    /**
     * 获取带有特定标签的消息
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun getMessagesByTag(tagId: String): Flow<List<com.companion.cc.data.local.entity.MessageEntity>> {
        return userIdFlow.flatMapLatest { userId ->
            if (userId.isEmpty()) {
                flowOf(emptyList())
            } else {
                tagDao.getMessagesByTag(userId, tagId)
            }
        }
    }

    // ==================== 头像管理 ====================

    /**
     * 保存用户头像
     */
    fun saveUserAvatar(avatarUrl: String?) {
        viewModelScope.launch {
            settingsManager.saveUserAvatar(avatarUrl)
            Logger.d("ChatViewModel", "用户头像已保存")
        }
    }

    /**
     * 保存 AI 伴侣头像
     */
    fun saveCompanionAvatar(companionId: String, avatarUrl: String?) {
        val owner = userIdFlow.value
        viewModelScope.launch {
            settingsManager.saveCompanionAvatar(owner, companionId, avatarUrl)
            Logger.d("ChatViewModel", "伴侣 $companionId 头像已保存")
        }
    }

    /** Keep one small thread of continuity without turning every exchange into a task. */
    private suspend fun rememberConversationThread(
        userId: String,
        companionId: String,
        userText: String,
        assistantText: String,
        action: String? = null,
        declaredScene: com.companion.cc.domain.character.SceneState? = null
    ) {
        runCatching {
            val previous = innerStateRepository.load(userId, companionId)
            val cleanUser = userText.trim().replace(Regex("\\s+"), " ")
            val cleanAssistant = assistantText.trim().replace(Regex("\\s+"), " ")
            if (cleanAssistant.isBlank()) return@runCatching

            val caringAbout = when {
                cleanUser.contains('？') || cleanUser.contains('?') -> previous.caringAbout
                com.companion.cc.domain.memory.ReflectionEvidence.isCorrection(cleanUser) -> ""
                cleanUser.contains("想", true) || cleanUser.contains("希望", true) || cleanUser.contains("担心", true) ->
                    cleanUser.take(90)
                else -> previous.caringAbout
            }
            val unfinished = when {
                cleanAssistant.endsWith("？") || cleanAssistant.endsWith("?") -> ""
                cleanAssistant.contains("下次") || cleanAssistant.contains("还想") -> cleanAssistant.take(100)
                else -> ""
            }
            val lifeThread = when {
                cleanAssistant.endsWith("？") || cleanAssistant.endsWith("?") -> ""
                cleanAssistant.contains("读", true) || cleanAssistant.contains("看到") -> cleanAssistant.take(100)
                cleanAssistant.contains("画", true) || cleanAssistant.contains("作品") -> cleanAssistant.take(100)
                cleanAssistant.contains("正在") || cleanAssistant.contains("还没") -> cleanAssistant.take(100)
                else -> previous.lifeThread
            }
            val nowMs = clock.millis()
            val now = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), clock.zone)
            val character = customCharacterRepository.getCharacterByIdForUser(companionId, userId)
            val rhythm = character?.rhythm ?: CompanionRhythmDefaults.forCharacter(companionId)
            val emotion = emotionalEngine.getEmotionalState(userId, companionId)
            val elapsed = if (previous.lastInteractionAt > 0L) nowMs - previous.lastInteractionAt else 0L
            val initial = com.companion.cc.domain.character.PersonalLife.initial(previous, character)
            val continuing = previous.lastInteractionAt > 0L && elapsed in 0 until RecentActivity.WINDOW_MS
            val advanced = CompanionMindEngine.advance(initial, emotion, rhythm, now.hour + now.minute / 60.0, elapsed)
            val transitioned = InnerStateTransition.afterInteraction(
                previous = advanced.state.copy(caringAbout = caringAbout, unfinishedThought = unfinished, lifeThread = lifeThread),
                temperament = emotionalEngine.temperamentFor(companionId),
                emotionalState = emotion,
                userMessage = cleanUser,
                now = nowMs
            )
            val scene = SceneContinuityPolicy.update(transitioned, cleanAssistant, action, nowMs, declaredScene)
            val remembered = if (character == null) {
                val listening = com.companion.cc.domain.character.UserTurnIntent.nextListeningTurns(
                    com.companion.cc.domain.character.UserTurnIntent.of(cleanUser), continuing, previous.listeningTurns
                )
                scene.copy(listeningTurns = listening)
            } else com.companion.cc.domain.character.PersonalLife.remember(character, previous, scene, cleanUser, assistantText, nowMs)
            innerStateRepository.save(userId, companionId, remembered)
            if (_currentCompanionId.value == companionId && userIdFlow.value == userId) {
                _life.value = _life.value?.copy(stage = transitioned.relationshipStage, rhythm = rhythm)
            }
        }.onFailure { Logger.w("ChatViewModel", "更新角色内在状态失败", it) }
    }

    override fun onCleared() {
        val failed = turn
        if (failed != null && _failedDraft.value != null && failed.anchor == null && failed.pending != null &&
            failed.user == userIdFlow.value && getDraft(failed.character).isBlank()) {
            saveDraft(failed.character, failed.snapshot().drop(failed.persisted).joinToString("\n") { it.content })
        }
        super.onCleared()
    }
}
