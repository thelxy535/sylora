package com.companion.cc.ui.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemorySourceWriter
import com.companion.cc.data.local.repository.ReflectionJobScheduler
import com.companion.cc.di.ApplicationScope
import com.companion.cc.domain.manager.*
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CharacterVoiceResolver
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterSessionCaches
import com.companion.cc.domain.character.TemperamentDirective
import com.companion.cc.domain.character.ResolvedCharacterPrompt
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.InnerStateTransition
import com.companion.cc.domain.character.SceneContinuityPolicy
import com.companion.cc.domain.character.ActionContinuityPolicy
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.message.MessageContentParser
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
import com.companion.cc.domain.memory.MemoryRetrievalService
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.util.Logger
import com.companion.cc.util.NetworkMonitor
import com.companion.cc.util.NetworkState
import com.companion.cc.util.NotificationHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import javax.inject.Inject

data class MemoryRetrievalTraceReference(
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

private sealed interface FailedChatRequest {
    val userId: String
    val companionId: String

    data class Text(
        override val userId: String,
        override val companionId: String,
        val content: String
    ) : FailedChatRequest

    data class Image(
        override val userId: String,
        override val companionId: String,
        val content: String,
        val imageUri: Uri,
        val userMessage: Message? = null
    ) : FailedChatRequest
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
    private val sendMessageUseCase: SendMessageUseCase,
    private val streamSendMessageUseCase: StreamSendMessageUseCase,
    private val memoryRetrievalService: MemoryRetrievalService,
    private val steppedThinkingUseCase: SteppedThinkingUseCase,
    private val detectEmotionUseCase: DetectEmotionUseCase,
    private val messageRepository: MessageRepository,
    private val memoryManagementUseCase: MemoryManagementUseCase,
    private val memorySourceWriter: MemorySourceWriter,
    private val reflectionJobScheduler: ReflectionJobScheduler,

    // 新的依赖（新功能）
    private val memoryLayerManager: MemoryLayerManager,
    private val emotionalEngine: EmotionalEngine,
    private val personalityManager: PersonalityManager,
    private val contextManager: ContextManager,
    private val voiceManager: VoiceManager,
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
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val stateCache = mutableMapOf<String, Any>()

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

    private suspend fun appendMemory2Context(
        basePrompt: String,
        userId: String,
        companionId: String,
        query: String
    ): String {
        _latestMemoryRetrievalTrace.value = null
        return runCatching {
            val scope = MemoryScopeKey.forCharacter(userId, companionId)
            val result = memoryRetrievalService.retrieve(query, scope)
            _latestMemoryRetrievalTrace.value = MemoryRetrievalTraceReference(companionId, result.traceId)
            val prompt = StringBuilder(basePrompt)
            if (result.memories.isNotEmpty()) {
                prompt.append("\n\n【已确认的长期记忆】\n")
                prompt.append(result.memories.joinToString("\n") { "- ${it.node.content}" })
            }
            // V9PM 自我叙事：TA 对这段关系的当前理解（独立于相关记忆召回）
            val narratives = runCatching { memoryRetrievalService.relationshipNarratives(scope) }
                .getOrDefault(emptyList())
            if (narratives.isNotEmpty()) {
                prompt.append("\n\n【我对这段关系的理解】\n")
                prompt.append(narratives.joinToString("\n") { "- ${it.content}" })
            }
            prompt.toString()
        }.getOrElse { error ->
            Logger.w("ChatViewModel", "Memory 2.0 retrieval fallback: ${error.message}")
            _error.value = ChatError.UnknownError(
                message = "Memory retrieval unavailable: ${error.message ?: "unknown"}",
                userMessage = "长期记忆暂不可用，本次回复未使用长期记忆",
                canRetry = false
            )
            basePrompt
        }
    }

    // V9 造人·第二层：把 TA 的内在状态翻译成行为指令（心情真正影响说话方式）
    private fun appendTemperamentDirective(basePrompt: String, userId: String, companionId: String): String {
        val state = emotionalEngine.getEmotionalState(userId, companionId)
        val directive = TemperamentDirective.build(state, emotionalEngine.temperamentFor(companionId))
        return basePrompt + "\n\n" + directive
    }

    private fun upsertMessageInState(message: Message) {
        val currentMessages = _messages.value.toMutableList()
        val index = currentMessages.indexOfFirst { it.id == message.id }
        if (index >= 0) currentMessages[index] = message else currentMessages.add(message)
        _messages.value = currentMessages
    }

    private fun commitActiveStreamMessage(message: Message): Message {
        upsertMessageInState(message)
        clearActiveStream(removePlaceholder = false)
        return message
    }

    private fun activeStreamText(messageId: String): String =
        _activeStream.value?.takeIf { it.assistantMessageId == messageId }?.text.orEmpty()

    /** Clears the transient stream without leaving an empty assistant row behind. */
    private fun clearActiveStream(removePlaceholder: Boolean) {
        val messageId = activeAssistantMessageId
        if (removePlaceholder && messageId != null) {
            _messages.value = _messages.value.filterNot { it.id == messageId }
        }
        activeAssistantMessageId = null
        activePartialResponse = ""
        _activeStream.value = null
    }

    /**
     * A transport-level empty response is not a conversation turn. Remove the transient
     * placeholder and expose a retryable failure without writing synthetic assistant text
     * to Room or the memory source pipeline.
     */
    private fun finishEmptyResponse(companionId: String) {
        val partialResponse = activePartialResponse.takeIf { it.isNotBlank() }.orEmpty()
        clearActiveStream(removePlaceholder = true)
        _latestStreamingMessageId.value = null
        if (_error.value == null) {
            _error.value = ChatError.UnknownError(
                message = "The model returned an empty response",
                userMessage = "服务暂时无响应，请稍后重试",
                canRetry = true
            )
        }
        typingStateManager.stopTyping(companionId)
        onlineStatusManager.setOffline(companionId)
        _isLoading.value = false
        _sendState.value = ChatSendState.RetryableFailure(
            companionId = companionId,
            partialResponse = partialResponse,
            message = "服务暂时无响应"
        )
        activeSendJob = null
    }

    private fun persistEmotionSnapshot(userId: String, companionId: String) {
        viewModelScope.launch {
            settingsManager.saveEmotionSnapshot(
                "$userId:$companionId",
                EmotionalStateCodec.encode(emotionalEngine.getEmotionalState(userId, companionId))
            )
        }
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

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    private var loadingCompanionId: String? = null // V9PM：同一会话去重（双调用=双倍查询+双 collect）
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _sendState = MutableStateFlow<ChatSendState>(ChatSendState.Idle)
    val sendState: StateFlow<ChatSendState> = _sendState.asStateFlow()
    private var activeSendJob: Job? = null
    private var activePartialResponse: String = ""
    private var activeAssistantMessageId: String? = null

    private val _error = MutableStateFlow<ChatError?>(null)
    val error: StateFlow<ChatError?> = _error.asStateFlow()

    private val _latestMemoryRetrievalTrace = MutableStateFlow<MemoryRetrievalTraceReference?>(null)
    val latestMemoryRetrievalTrace: StateFlow<MemoryRetrievalTraceReference?> =
        _latestMemoryRetrievalTrace.asStateFlow()

    private var lastFailedRequest: FailedChatRequest? = null

    // 网络状态
    val networkState: StateFlow<NetworkState> = networkMonitor.networkState.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NetworkState.Online
    )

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
    val emotionalState: StateFlow<EmotionalState> = emotionalEngine.currentState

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
    // V7 五材质风格（GLASS/MATTE/LIQUID/FABRIC/SANDBLASTED），设置页可切
    val materialStyle: StateFlow<String> = settingsManager.materialStyleFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        "GLASS"
    )
    val userAvatar: StateFlow<String?> = settingsManager.userAvatarFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // 当前伴侣头像（动态根据 companionId 获取）
    private val _currentCompanionId = MutableStateFlow<String?>(null)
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
    val recognitionResult: StateFlow<String?> = voiceManager.recognitionResult
    val isSpeaking: StateFlow<Boolean> = voiceManager.isSpeaking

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

    init {
    android.util.Log.i("ChatPerf", "vm-init-start " + System.currentTimeMillis())
        // 初始化语音管理器
        voiceManager.initialize()

        // 监听识别结果
        viewModelScope.launch {
            voiceManager.recognitionResult.collect { result ->
                result?.let {
                    // 自动填充识别的文字
                    Logger.d("ChatViewModel", "语音识别结果: $it")
                }
            }
        }
    }

    /**
     * 设置当前角色（统一通过 CharacterCatalog 加载）
     * @param characterId 角色ID（内置或自定义）
     */
    fun setCharacter(characterId: String) {
        _currentCharacterId.value = characterId
        _currentCompanionId.value = characterId
        _characterMissing.value = false

        // 加载角色的聊天历史
        loadMessages(characterId)

        // 通过 CharacterCatalog 加载角色信息
        viewModelScope.launch {
            try {
                // V9PM：目录/解析重活移出主线程（首次进聊天必卡的根源），逻辑顺序不变
                val (userId, character, resolved) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val uid = getUserId()
                    val ch = characterCatalog.getCharacter(characterId)
                    val res = if (ch != null) characterPromptResolver.resolve(characterId) else null
                    Triple(uid, ch, res)
                }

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
                            _characterVoice.value = runCatching {
                                customCharacterRepository.getCharacterByIdForUser(characterId, userId)?.voiceConfig
                            }.getOrNull()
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

    fun saveDraft(companionId: String, text: String) {
        CharacterSessionCaches.saveDraft(companionId, text)
    }

    fun getDraft(companionId: String): String = CharacterSessionCaches.draft(companionId)

    fun clearDraft(companionId: String) {
        CharacterSessionCaches.clearDraft(companionId)
    }

    // ==================== 消息重试 ====================

    fun stopSending() {
        streamSendMessageUseCase.cancelActiveRequest()
        activeSendJob?.cancel()
    }

    /**
     * 重试最后一次失败的消息
     */
    fun retryLastMessage() {
        val request = lastFailedRequest ?: run {
            Logger.w("ChatViewModel", "【重试】没有可重试的消息")
            return
        }
        Logger.d("ChatViewModel", "【重试】重试发送消息")
        discardActivePartialResponse()
        _error.value = null
        when (request) {
            is FailedChatRequest.Text -> sendMessage(
                request.companionId,
                request.content,
                persistUserMessage = false,
                expectedUserId = request.userId
            )
            is FailedChatRequest.Image -> sendMessageWithImageInternal(
                companionId = request.companionId,
                text = request.content,
                imageUri = request.imageUri,
                existingUserMessage = request.userMessage,
                expectedUserId = request.userId,
                isRetry = true
            )
        }
    }

    /**
     * 清除错误状态
     */
    private fun discardActivePartialResponse() {
        clearActiveStream(removePlaceholder = true)
        _latestStreamingMessageId.value = null
    }

    fun clearError() {
        _error.value = null
    }

    // ==================== 消息搜索 ====================

    /**
     * 搜索消息
     *
     * @param query 搜索关键词
     * @param companionId 限定伴侣ID（可选，为空则搜索所有对话）
     */
    fun searchMessages(query: String, companionId: String? = null) {
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _searchQuery.value = ""
            _isSearching.value = false
            return
        }

        _searchQuery.value = query
        _isSearching.value = true

        viewModelScope.launch {
            try {
                val userId = getUserId()
                messageRepository.searchMessages(userId, companionId, query).collect { results ->
                    _searchResults.value = results
                }
            } catch (e: CancellationException) {
                // 协程取消是正常的
                throw e
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "搜索消息失败", e)
                _searchResults.value = emptyList()
            } finally {
                _isSearching.value = false
            }
        }
    }

    /**
     * 清除搜索结果
     */
    fun clearSearch() {
        _searchQuery.value = ""
        _searchResults.value = emptyList()
        _isSearching.value = false
    }

    // ==================== 加载消息 ====================

    fun loadMessages(companionId: String) {
        if (loadingCompanionId == companionId) return // V9PM 去重
        loadingCompanionId = companionId
        viewModelScope.launch {
            try {
                // 设置当前 companionId，用于加载对应的头像
                _currentCompanionId.value = companionId
                android.util.Log.i("ChatPerf", "load-start " + System.currentTimeMillis())
                val userId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val uid0 = getUserId()
                    // 设置当前会话
                    contextManager.setCurrentSession(uid0, companionId)
                    emotionalEngine.setCurrentSession(uid0, companionId)
                    uid0
                }
                val cacheKey = "$userId:$companionId"
                // V9PM：缓存优先——重进聊天立即显示上次内容，消除空白期
                CharacterSessionCaches.messages[cacheKey]?.let { cached ->
                    if (_messages.value.isEmpty()) _messages.value = cached
                }

                // V9 造人：恢复 TA 的内在状态并按时间衰减（重启不失忆）
                viewModelScope.launch {
                    val restored = EmotionalStateCodec.decode(settingsManager.loadEmotionSnapshot("$userId:$companionId"))
                    if (restored != null) {
                        emotionalEngine.setEmotionalState(userId, companionId, restored)
                        emotionalEngine.applyTimeDecay(userId, companionId)
                        persistEmotionSnapshot(userId, companionId)
                    }
                }
                // V9 造人：自定义角色脾气参数接线（Big Five → 脾气五参，入库角色即刻生效）
                viewModelScope.launch {
                    runCatching {
                        customCharacterRepository.getCharacterByIdForUser(companionId, userId)?.personality
                    }.getOrNull()?.let { traits ->
                        emotionalEngine.setTemperament(
                            companionId,
                            com.companion.cc.domain.character.TemperamentProfile.fromPersonality(traits)
                        )
                    }
                }

                // Room Flow 自动监听数据库变化，无需轮询
                    var lastMarkedReadAt = 0L
                    getMessagesUseCase(userId, companionId).collect { messageList ->
                    _messages.value = messageList
                    CharacterSessionCaches.messages[cacheKey] = messageList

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

    // ==================== 发送消息（完整集成版）====================

    /**
     * 发送带图片的消息（多模态）
     *
     * 流程：
     * 1. 调用 VisionManager 理解图片
     * 2. 将视觉理解结果注入到用户消息
     * 3. 调用主对话模型（结合人格 + 记忆 + 视觉信息）
     */
    fun sendMessageWithImage(companionId: String, text: String, imageUri: Uri): Boolean =
        sendMessageWithImageInternal(companionId, text, imageUri)

    private fun sendMessageWithImageInternal(
        companionId: String,
        text: String,
        imageUri: Uri,
        existingUserMessage: Message? = null,
        expectedUserId: String? = null,
        isRetry: Boolean = false
    ): Boolean {
        if (_isLoading.value || activeSendJob?.isActive == true) return false
        if (_characterMissing.value) {
            _error.value = ChatError.CharacterNotFound
            return false
        }
        Logger.d("ChatViewModel", "========== 开始发送带图片的消息 ==========")
        Logger.d("ChatViewModel", "companionId: $companionId, text: $text, imageUri: $imageUri")

        if (!isRetry) lastFailedRequest = null
        activePartialResponse = ""
        _sendState.value = ChatSendState.Sending(companionId)
        activeSendJob = applicationScope.launch(Dispatchers.Main) {
            _isLoading.value = true
            _error.value = null

            // 标记该角色正在回复
            typingStateManager.startTyping(companionId)
            onlineStatusManager.setOnline(companionId)

            try {
                val userId = getUserId()
                require(expectedUserId == null || expectedUserId == userId) {
                    "当前账户已变化，不能重试其他账户的图片消息"
                }
                lastFailedRequest = FailedChatRequest.Image(
                    userId = userId,
                    companionId = companionId,
                    content = text,
                    imageUri = imageUri,
                    userMessage = existingUserMessage
                )
                val resolvedPrompt = resolvePromptForRequest(userId, companionId)
                val timestamp = System.currentTimeMillis()
                val sessionId = "${userId}_${companionId}_${timestamp}"

                // === 1. 记录事件（首次图片消息）===
                if (!isRetry) {
                    eventTracker.trackEvent(
                        userId = userId,
                        companionId = companionId,
                        eventType = com.companion.cc.domain.model.EventType.MESSAGE_WITH_IMAGE,
                        metadata = mapOf(
                            "textLength" to text.length.toString(),
                            "hasText" to text.isNotBlank().toString()
                        )
                    )
                }

                // === 2. 视觉理解 ===
                Logger.d("ChatViewModel", "开始视觉理解...")
                Logger.d("ChatViewModel", "imageUri: $imageUri")
                val conversationContext = _messages.value.takeLast(3).map { it.content }
                Logger.d("ChatViewModel", "对话上下文: ${conversationContext.size} 条")

                val visionAnalysis = try {
                    visionManager.analyzeImage(
                        imageUri = imageUri,
                        userText = text,
                        conversationContext = conversationContext,
                        characterId = companionId
                    )
                } catch (e: VisionError) {
                    // 视觉理解失败时，继续流程但不带分析结果
                    Logger.e("ChatViewModel", "视觉理解失败，继续发送不带分析的消息", e)
                    null
                }

                val analysisText = visionAnalysis?.toNaturalLanguage()
                Logger.d("ChatViewModel", "视觉理解结果: ${analysisText ?: "失败"}")

                // === 2. 组装完整的用户消息（文字 + 图片引用 + 视觉理解）===
                val userMessage = existingUserMessage ?: Message(
                    id = "${timestamp}_${java.util.UUID.randomUUID()}_user",
                    userId = userId,
                    companionId = companionId,
                    role = MessageRole.USER,
                    content = text,
                    timestamp = timestamp,
                    imageUrl = imageUri.toString(),
                    imageAnalysis = analysisText
                )
                require(
                    userMessage.userId == userId &&
                        userMessage.companionId == companionId &&
                        userMessage.role == MessageRole.USER &&
                        userMessage.imageUrl == imageUri.toString()
                ) { "重试图片消息与原始会话不匹配" }
                lastFailedRequest = FailedChatRequest.Image(
                    userId = userId,
                    companionId = companionId,
                    content = text,
                    imageUri = imageUri,
                    userMessage = userMessage
                )

                // The stable message ID plus INSERT IGNORE makes retries idempotent.
                messageRepository.saveMessage(userMessage)
                retainMemorySource(userMessage)
                upsertMessageInState(userMessage)

                // === 3. 构建增强的对话内容（注入视觉信息）===
                val enhancedUserMessage = if (visionAnalysis != null) {
                    buildEnhancedMessageWithVision(text, visionAnalysis)
                } else {
                    // 视觉理解失败时，使用纯文字 + 简单的图片提示
                    if (text.isNotBlank()) {
                        "用户发送了一张图片，并说：「$text」"
                    } else {
                        "用户发送了一张图片"
                    }
                }

                // === 4. 调用主对话系统（复用现有逻辑）===
                // 情感分析
                emotionalEngine.detectEmotion(enhancedUserMessage)
                val currentEmotion = emotionalEngine.currentState.value
                persistEmotionSnapshot(userId, companionId)

                // 上下文管理
                contextManager.setCurrentSession(userId, companionId)
                contextManager.addMessage(enhancedUserMessage, MessageRole.USER)

                // 多层记忆系统
                val memoryContext = memoryLayerManager.getMemoryContext(
                    userId = userId,
                    companionId = companionId
                )

                // 人格配置 + 统一组装（长期记忆 + 自我叙事 + 情绪指令）
                val baseSystem = personalityManager.generateSystemPrompt(
                    companionId = companionId,
                    userId = userId,
                    memoryContext = memoryContext
                )
                val systemPrompt = characterReplyAssembler.assemble(
                    baseSystem = baseSystem,
                    userId = userId,
                    companionId = companionId,
                    query = enhancedUserMessage,
                    onTrace = { traceId ->
                        _latestMemoryRetrievalTrace.value = MemoryRetrievalTraceReference(companionId, traceId)
                    },
                    onRetrievalError = { error ->
                        Logger.w("ChatViewModel", "Memory 2.0 retrieval fallback: " + (error.message ?: "unknown"))
                        _error.value = ChatError.UnknownError(
                            message = "Memory retrieval unavailable: " + (error.message ?: "unknown"),
                            userMessage = "长期记忆暂不可用，本次回复未使用长期记忆",
                            canRetry = false
                        )
                    }
                )

                // API 参数来自本次请求刚解析的持久化配置
                val apiParams = com.companion.cc.domain.manager.ApiParameters(
                    temperature = resolvedPrompt.config.apiParameters.temperature.toDouble(),
                    topP = resolvedPrompt.config.apiParameters.topP.toDouble(),
                    frequencyPenalty = resolvedPrompt.config.apiParameters.frequencyPenalty.toDouble(),
                    presencePenalty = resolvedPrompt.config.apiParameters.presencePenalty.toDouble(),
                    maxTokens = resolvedPrompt.config.apiParameters.maxTokens
                )

                // 图片消息走与普通消息相同的上下文策略，避免两条发送路径记忆不一致。
                val persistedMessages = runCatching {
                    messageRepository.getLatestMessagesOnce(userId, companionId, limit = 100)
                }.getOrNull().orEmpty()
                val proactiveMessages = runCatching {
                    messageRepository.getProactiveMessagesOnce(userId, companionId)
                }.getOrNull().orEmpty()
                val relevantMessages = runCatching {
                    messageRepository.searchMessagesOnce(userId, companionId, enhancedUserMessage)
                }.getOrNull().orEmpty()
                val contextSource = (_messages.value + persistedMessages + proactiveMessages + relevantMessages)
                    .distinctBy { it.id }
                val conversationHistory = com.companion.cc.domain.chat.ConversationContextBuilder.build(
                    messages = contextSource,
                    maxMessages = 24,
                    maxCharacters = 12_000,
                    maxTokens = 3_000,
                    relevantMessageIds = relevantMessages.map { it.id }.toSet()
                )

                // === 5. 流式调用主对话模型 ===
                val assistantMessageId = "${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_assistant"
                activeAssistantMessageId = assistantMessageId
                val assistantContent = StringBuilder()
                activePartialResponse = ""

                _latestStreamingMessageId.value = assistantMessageId
                _activeStream.value = ActiveStreamState(assistantMessageId, companionId, "")
                _messages.value = _messages.value + Message(
                    id = assistantMessageId,
                    userId = userId,
                    companionId = companionId,
                    role = MessageRole.ASSISTANT,
                    content = "",
                    timestamp = System.currentTimeMillis()
                )

                streamSendMessageUseCase(
                    systemPrompt = systemPrompt,
                    conversationHistory = conversationHistory,
                    apiParams = apiParams,
                    userId = userId,
                    characterId = companionId
                ).catch { e ->
                    Logger.e("ChatViewModel", "API调用失败", e)
                    throw e
                }.collect { chunk ->
                    assistantContent.append(chunk)
                    val currentContent = assistantContent.toString()
                    activePartialResponse = currentContent
                    _activeStream.value = ActiveStreamState(
                        assistantMessageId = assistantMessageId,
                        companionId = companionId,
                        text = currentContent,
                        sequence = (_activeStream.value?.sequence ?: 0L) + 1L
                    )
                    _sendState.value = ChatSendState.Streaming(companionId, currentContent)
                }

                if (assistantContent.isBlank()) {
                    Logger.e("ChatViewModel", "图片 API 返回空响应，丢弃临时助手占位消息")
                    finishEmptyResponse(companionId)
                    return@launch
                }

                // === 6. 保存助手消息（应用风格调整 + 对白/动作分离）===
                val finalAssistantMessage = _messages.value
                    .find { it.id == assistantMessageId }
                    ?.copy(content = activeStreamText(assistantMessageId))
                finalAssistantMessage?.let { msg ->
                    contextManager.addMessage(msg.content, MessageRole.ASSISTANT)

                    val adjustedContent = personalityManager.adjustResponse(
                        response = msg.content,
                        companionId = companionId
                    )

                    val parsed = parseMessageContent(adjustedContent)
                    val dialogue = parsed.dialogue
                    val parsedAction = parsed.action
                    val previousState = runCatching {
                        innerStateRepository.load(userId, companionId)
                    }.getOrNull() ?: InnerState()
                    val action = ActionContinuityPolicy.accept(parsedAction, previousState.recentAction)

                    val finalMessage = if (adjustedContent != msg.content || action != null) {
                        msg.copy(content = dialogue, action = action)
                    } else {
                        msg
                    }

                    messageRepository.saveMessage(finalMessage)
                    rememberConversationThread(userId, companionId, userMessage.content, finalMessage.content, finalMessage.action, parsed.scene)
                    retainMemorySource(finalMessage)
                    enqueueReflectionJob(finalMessage)
                    commitActiveStreamMessage(finalMessage)
                    NotificationHelper.sendIncomingReplyNotification(
                        context = appContext,
                        companionName = _currentCharacter.value?.name ?: "弦曜",
                        content = finalMessage.content,
                        companionId = companionId
                    )
                }

                // === 7. TTS 播报 ===
                if (_autoPlayTTS.value && finalAssistantMessage != null) {
                    speakAsCharacter(finalAssistantMessage.content)
                }

                // 更新统计
                updateConversationStats(companionId, _messages.value)

                // === 8. 记录交互时间（成功完成后才记录）===
                timeContextManager.recordInteraction(
                    userId = userId,
                    companionId = companionId,
                    sessionId = sessionId
                )
                lastFailedRequest = null

                // 延迟清空流式标记
                val animationDelay = (finalAssistantMessage?.content?.length ?: 0) * 30L + 500L
                launch {
                    delay(animationDelay)
                    _latestStreamingMessageId.value = null
                }

                _activeStream.value = null
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)
                _isLoading.value = false
                _sendState.value = ChatSendState.Idle
                activeSendJob = null

            } catch (e: CancellationException) {
                val partialResponse = activePartialResponse
                clearActiveStream(removePlaceholder = true)
                _latestStreamingMessageId.value = null
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)
                _isLoading.value = false
                _sendState.value = ChatSendState.Cancelled(companionId, partialResponse)
                activeSendJob = null
                throw e
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "发送带图片消息失败", e)
                val partialResponse = activePartialResponse
                _latestStreamingMessageId.value = null
                _error.value = e.toChatError()
                clearActiveStream(removePlaceholder = true)
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)
                _isLoading.value = false
                _sendState.value = ChatSendState.Idle
                activeSendJob = null
                _sendState.value = ChatSendState.RetryableFailure(
                    companionId = companionId,
                    partialResponse = partialResponse,
                    message = e.message ?: "发送失败"
                )
                activeSendJob = null
            }
        }
        return true
    }

    /**
     * 构建增强的用户消息（注入视觉理解结果）
     *
     * 格式：用户原话 + [图片中看到的内容: 视觉理解]
     */
    private fun buildEnhancedMessageWithVision(userText: String, visionAnalysis: com.companion.cc.domain.model.VisionAnalysis): String {
        val visionPart = visionAnalysis.toNaturalLanguage()

        return if (userText.isNotBlank()) {
            "$userText\n\n[图片中看到的内容: $visionPart]"
        } else {
            "[发送了一张图片]\n\n[图片中看到的内容: $visionPart]"
        }
    }

    fun sendMessage(companionId: String, content: String): Boolean =
        sendMessage(companionId, content, persistUserMessage = true)

    private fun sendMessage(
        companionId: String,
        content: String,
        persistUserMessage: Boolean,
        expectedUserId: String? = null
    ): Boolean {
        if (content.isBlank() || _isLoading.value || activeSendJob?.isActive == true) return false
        if (_characterMissing.value) {
            _error.value = ChatError.CharacterNotFound
            return false
        }

        // 应用级 scope：切换页面不打断已开始的回复，stopSending()/清空会话时显式取消。
        if (expectedUserId == null) lastFailedRequest = null
        activePartialResponse = ""
        _sendState.value = ChatSendState.Sending(companionId)
        activeSendJob = applicationScope.launch(Dispatchers.Main) {
            _isLoading.value = true
            _error.value = null

            // 标记该角色正在回复（持久化状态）
            typingStateManager.startTyping(companionId)
            onlineStatusManager.setOnline(companionId)  // 同步到全局状态

            Logger.d("ChatViewModel", "=== 开始发送消息 ===")

            try {
                val userId = getUserId()
                require(expectedUserId == null || expectedUserId == userId) {
                    "当前账户已变化，不能重试其他账户的消息"
                }
                lastFailedRequest = FailedChatRequest.Text(userId, companionId, content)
                val resolvedPrompt = resolvePromptForRequest(userId, companionId)
                val timestamp = System.currentTimeMillis()
                val sessionId = "${userId}_${companionId}_${timestamp}"

                // === 1. 记录事件（不记录交互时间，因为需要先获取"之前"的时间上下文）===
                eventTracker.trackEvent(
                    userId = userId,
                    companionId = companionId,
                    eventType = com.companion.cc.domain.model.EventType.MESSAGE_SENT,
                    metadata = mapOf("contentLength" to content.length.toString())
                )

                // === 2. 情感分析 ===
                emotionalEngine.detectEmotion(content)
                val currentEmotion = emotionalEngine.currentState.value
                persistEmotionSnapshot(userId, companionId)

                // === 3. 上下文管理 ===
                contextManager.setCurrentSession(userId, companionId)
                contextManager.addMessage(content, MessageRole.USER)

                val replyTargetId = runCatching {
                    messageRepository.getLatestMessagesOnce(userId, companionId, limit = 20)
                        .lastOrNull()
                        ?.takeIf { it.origin == "proactive" }
                        ?.id
                }.getOrNull()

                // === 4. 创建用户消息 ===
                val userMessage = Message(
                    id = "${timestamp}_${java.util.UUID.randomUUID()}_user",
                    userId = userId,
                    companionId = companionId,
                    role = MessageRole.USER,
                    content = content,
                    timestamp = timestamp,
                    emotion = currentEmotion.mood.name.lowercase(),
                    replyToId = replyTargetId
                )

                // 保存用户消息（重试沿用已入库的那条）
                if (persistUserMessage) {
                    messageRepository.saveMessage(userMessage)
                    retainMemorySource(userMessage)
                    _messages.value = _messages.value + userMessage
                }

                // === 4. 多层记忆系统 ===
                val memoryContext = memoryLayerManager.getMemoryContext(
                    userId = userId,
                    companionId = companionId
                )

                // === 5. 人格配置 + 统一组装（长期记忆 + 自我叙事 + 情绪指令）===
                val baseSystem = personalityManager.generateSystemPrompt(
                    companionId = companionId,
                    userId = userId,
                    memoryContext = memoryContext
                )
                val systemPrompt = characterReplyAssembler.assemble(
                    baseSystem = baseSystem,
                    userId = userId,
                    companionId = companionId,
                    query = content,
                    onTrace = { traceId ->
                        _latestMemoryRetrievalTrace.value = MemoryRetrievalTraceReference(companionId, traceId)
                    },
                    onRetrievalError = { error ->
                        Logger.w("ChatViewModel", "Memory 2.0 retrieval fallback: " + (error.message ?: "unknown"))
                        _error.value = ChatError.UnknownError(
                            message = "Memory retrieval unavailable: " + (error.message ?: "unknown"),
                            userMessage = "长期记忆暂不可用，本次回复未使用长期记忆",
                            canRetry = false
                        )
                    }
                )

                // === 6. 思考链（可选，失败不影响主流程）===
                try {
                    steppedThinkingUseCase(
                        companionId = companionId,
                        userMessage = content,
                        currentState = emotionalEngine.currentState.value,
                        recentMemories = formatMemoryContext(memoryContext)
                    )
                } catch (e: Exception) {
                    Logger.e("ChatViewModel", "思考链失败", e)
                }

                // === 7. 获取API参数（来自本次请求解析的持久化配置）===
                val apiParams = com.companion.cc.domain.manager.ApiParameters(
                    temperature = resolvedPrompt.config.apiParameters.temperature.toDouble(),
                    topP = resolvedPrompt.config.apiParameters.topP.toDouble(),
                    frequencyPenalty = resolvedPrompt.config.apiParameters.frequencyPenalty.toDouble(),
                    presencePenalty = resolvedPrompt.config.apiParameters.presencePenalty.toDouble(),
                    maxTokens = resolvedPrompt.config.apiParameters.maxTokens
                )

                // === 8. 构建对话历史（智能筛选）===
                // The UI intentionally keeps a small window, but request context must use
                // a fresh Room snapshot so a proactive message cannot be lost in Flow timing.
                val persistedMessages = runCatching {
                    messageRepository.getLatestMessagesOnce(
                        userId = userId,
                        companionId = companionId,
                        limit = 100
                    )
                }.getOrNull().orEmpty()
                val proactiveMessages = runCatching {
                    messageRepository.getProactiveMessagesOnce(userId, companionId)
                }.getOrNull().orEmpty()
                val relevantMessages = runCatching {
                    messageRepository.searchMessagesOnce(userId, companionId, content)
                }.getOrNull().orEmpty()
                val contextSource = (_messages.value + persistedMessages + proactiveMessages)
                    .plus(relevantMessages)
                    .distinctBy { it.id }
                val conversationHistory = com.companion.cc.domain.chat.ConversationContextBuilder.build(
                    messages = contextSource,
                    maxMessages = 24,
                    maxCharacters = 12_000,
                    maxTokens = 3_000,
                    relevantMessageIds = relevantMessages.map { it.id }.toSet()
                )

                // === 9. 调用API（流式）===
                val assistantMessageId = "${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_assistant"
                activeAssistantMessageId = assistantMessageId
                val assistantContent = StringBuilder()
                activePartialResponse = ""
                _latestStreamingMessageId.value = assistantMessageId
                _activeStream.value = ActiveStreamState(assistantMessageId, companionId, "")
                _messages.value = _messages.value + Message(
                    id = assistantMessageId,
                    userId = userId,
                    companionId = companionId,
                    role = MessageRole.ASSISTANT,
                    content = "",
                    timestamp = System.currentTimeMillis()
                )

                streamSendMessageUseCase(
                    systemPrompt = systemPrompt,
                    conversationHistory = conversationHistory,
                    apiParams = apiParams,
                    userId = userId,
                    characterId = companionId
                ).catch { e ->
                    Logger.e("ChatViewModel", "API调用失败: ${e.message}", e)
                    throw e
                }.collect { chunk ->
                    assistantContent.append(chunk)
                    val currentContent = assistantContent.toString()
                    activePartialResponse = currentContent
                    _activeStream.value = ActiveStreamState(
                        assistantMessageId = assistantMessageId,
                        companionId = companionId,
                        text = currentContent,
                        sequence = (_activeStream.value?.sequence ?: 0L) + 1L
                    )
                    _sendState.value = ChatSendState.Streaming(companionId, currentContent)
                }

                // === 10. 空响应检测 ===
                if (assistantContent.isBlank()) {
                    Logger.e("ChatViewModel", "API 返回空响应，丢弃临时助手占位消息")
                    finishEmptyResponse(companionId)
                    return@launch
                }

                // === 11. 保存助手消息（风格调整 + 对白/动作分离）===
                val finalAssistantMessage = _messages.value
                    .find { it.id == assistantMessageId }
                    ?.copy(content = activeStreamText(assistantMessageId))
                finalAssistantMessage?.let { msg ->
                    // 添加到上下文管理器
                    contextManager.addMessage(msg.content, MessageRole.ASSISTANT)

                    // 应用说话风格调整
                    val adjustedContent = personalityManager.adjustResponse(
                        response = msg.content,
                        companionId = companionId
                    )

                    // 解析对白和动作
                    val parsed = parseMessageContent(adjustedContent)
                    val dialogue = parsed.dialogue
                    val parsedAction = parsed.action
                    val previousState = runCatching {
                        innerStateRepository.load(userId, companionId)
                    }.getOrNull() ?: InnerState()
                    val action = ActionContinuityPolicy.accept(parsedAction, previousState.recentAction)

                    val finalMessage = if (adjustedContent != msg.content || action != null) {
                        msg.copy(content = dialogue, action = action)
                    } else {
                        msg
                    }

                    // 保存调整后的消息并一次性提交到历史快照
                    messageRepository.saveMessage(finalMessage)
                    rememberConversationThread(userId, companionId, userMessage.content, finalMessage.content, finalMessage.action, parsed.scene)
                     retainMemorySource(finalMessage)
                     enqueueReflectionJob(finalMessage)
                     commitActiveStreamMessage(finalMessage)
                     NotificationHelper.sendIncomingReplyNotification(
                         context = appContext,
                         companionName = _currentCharacter.value?.name ?: "弦曜",
                         content = finalMessage.content,
                         companionId = companionId
                     )
                 }

                // === 12. 语音输出 ===
                if (_autoPlayTTS.value && finalAssistantMessage != null) {
                    speakAsCharacter(finalAssistantMessage.content)
                }

                // === 13. 更新统计 ===
                updateConversationStats(companionId, _messages.value)

                // === 14. 记录交互时间（成功完成后才记录）===
                timeContextManager.recordInteraction(
                    userId = userId,
                    companionId = companionId,
                    sessionId = sessionId
                )

                Logger.d("ChatViewModel", "=== 消息发送完成 ===")

                // 延迟清空流式显示标记，给 UI 时间播放完打字机动画
                // 延迟时间：30ms * 字符数 + 500ms 缓冲
                val animationDelay = (finalAssistantMessage?.content?.length ?: 0) * 30L + 500L
                viewModelScope.launch {
                    delay(animationDelay)
                    _latestStreamingMessageId.value = null
                }

                // 移除正在回复标记
                activeAssistantMessageId = null
                activePartialResponse = ""
                lastFailedRequest = null
                _sendState.value = ChatSendState.Idle
                _activeStream.value = null
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)  // 同步到全局状态

                _isLoading.value = false
                activeSendJob = null

            } catch (e: CancellationException) {
                val partialResponse = activePartialResponse
                clearActiveStream(removePlaceholder = true)
                _latestStreamingMessageId.value = null
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)
                _isLoading.value = false
                _sendState.value = ChatSendState.Cancelled(companionId, partialResponse)
                activeSendJob = null
                throw e
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "发送消息异常", e)
                val partialResponse = activePartialResponse

                // 清空流式标记
                _latestStreamingMessageId.value = null

                // The original request was recorded before sending; preserve its resolved user ID for retry.

                // 使用类型化的错误处理
                _error.value = e.toChatError()

                // 发生错误时也要移除标记
                clearActiveStream(removePlaceholder = true)
                typingStateManager.stopTyping(companionId)
                onlineStatusManager.setOffline(companionId)

                _isLoading.value = false
                _sendState.value = ChatSendState.RetryableFailure(
                    companionId = companionId,
                    partialResponse = partialResponse,
                    message = e.message ?: "发送失败"
                )
                activeSendJob = null
            }
        }
        return true
    }

    // ==================== 语音功能 ====================

    fun startVoiceInput() {
        voiceManager.startVoiceInput()
    }

    fun stopVoiceInput() {
        voiceManager.stopVoiceInput()
    }

    fun speak(text: String, pitch: Float = 1.0f, speed: Float = 1.0f) {
        // V9PM 第 7 项：未显式指定时使用当前角色音色
        val cfg = _characterVoice.value
        val p = if (pitch == 1.0f) CharacterVoiceResolver.pitch(cfg) else pitch
        val s = if (speed == 1.0f) CharacterVoiceResolver.speed(cfg) else speed
        voiceManager.speak(text, p, s)
    }

    /** 以当前角色音色朗读（回复完成后的自动 TTS 使用）。 */
    private fun speakAsCharacter(text: String) {
        voiceManager.speak(
            text,
            CharacterVoiceResolver.pitch(_characterVoice.value),
            CharacterVoiceResolver.speed(_characterVoice.value)
        )
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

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
        viewModelScope.launch {
            try {
                // 从数据库删除
                messageRepository.deleteMessage(messageId)

                // 从 UI 列表移除
                val currentMessages = _messages.value.toMutableList()
                currentMessages.removeAll { it.id == messageId }
                _messages.value = currentMessages
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "删除消息失败", e)
                _error.value = ChatError.LocalStorageError("删除消息失败: ${e.message}")
            }
        }
    }

    fun updateMessageImportance(messageId: String, importance: Int) {
        viewModelScope.launch {
            try {
                messageRepository.updateMessageImportance(messageId, importance)

                // 更新 UI 列表中的消息
                val currentMessages = _messages.value.toMutableList()
                val index = currentMessages.indexOfFirst { it.id == messageId }
                if (index != -1) {
                    currentMessages[index] = currentMessages[index].copy(importance = importance)
                    _messages.value = currentMessages
                }
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "更新消息重要度失败", e)
            }
        }
    }

    fun toggleMessageFavorite(messageId: String) {
        viewModelScope.launch {
            try {
                // 获取当前消息状态
                val currentMessage = _messages.value.find { it.id == messageId }
                val newFavoriteState = !(currentMessage?.isFavorited ?: false)

                messageRepository.toggleMessageFavorite(messageId, newFavoriteState)

                // 更新 UI 列表中的消息
                val currentMessages = _messages.value.toMutableList()
                val index = currentMessages.indexOfFirst { it.id == messageId }
                if (index != -1) {
                    currentMessages[index] = currentMessages[index].copy(isFavorited = newFavoriteState)
                    _messages.value = currentMessages
                }
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "切换收藏状态失败", e)
            }
        }
    }

    /**
     * 编辑消息（重新发送）
     */
    fun editMessage(messageId: String, newContent: String, companionId: String) {
        viewModelScope.launch {
            try {
                // 找到要编辑的消息
                val message = _messages.value.find { it.id == messageId }
                if (message == null || message.role != MessageRole.USER) {
                    _error.value = ChatError.ConfigError("只能编辑用户消息")
                    return@launch
                }

                // 删除该消息及之后的所有消息
                val messageIndex = _messages.value.indexOf(message)
                val messagesToDelete = _messages.value.subList(messageIndex, _messages.value.size)
                messagesToDelete.forEach { msg ->
                    messageRepository.deleteMessage(msg.id)
                }

                // 更新 UI
                _messages.value = _messages.value.take(messageIndex)

                // 重新发送新内容
                sendMessage(companionId, newContent)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "编辑消息失败", e)
                _error.value = ChatError.LocalStorageError("编辑消息失败: ${e.message}")
            }
        }
    }

    /**
     * 重发消息
     */
    fun resendMessage(messageId: String, companionId: String) {
        viewModelScope.launch {
            try {
                val message = _messages.value.find { it.id == messageId }
                if (message == null || message.role != MessageRole.USER) {
                    _error.value = ChatError.ConfigError("只能重发用户消息")
                    return@launch
                }

                // 删除原消息及之后的消息并重新发送
                editMessage(messageId, message.content, companionId)
            } catch (e: Exception) {
                Logger.e("ChatViewModel", "重发消息失败", e)
                _error.value = ChatError.LocalStorageError("重发消息失败: ${e.message}")
            }
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 构建智能对话历史
     *
     * 优先级：
     * 1. 最近3条消息（保持连贯）
     * 2. 重要的历史消息（根据 importance）
     * 3. 填充到 maxMessages 条
     */
    private fun buildSmartConversationHistory(
        messages: List<Message>,
        maxMessages: Int = 10
    ): List<Map<String, String>> {
        if (messages.isEmpty()) return emptyList()

        val result = mutableListOf<Message>()

        // 1. 最近3条消息（必须包含）
        val recentMessages = messages.takeLast(3)
        result.addAll(recentMessages)

        // 2. 如果还有空间，添加重要的历史消息
        val remainingSlots = maxMessages - recentMessages.size
        if (remainingSlots > 0) {
            val olderMessages = messages.dropLast(3)

            // 按重要性排序
            val importantMessages = olderMessages
                .sortedByDescending { it.importance }
                .take(remainingSlots)
                .sortedBy { it.timestamp } // 恢复时间顺序

            result.addAll(0, importantMessages)
        }

        // 3. 转换为 API 格式
        return result.map { msg ->
            mapOf(
                "role" to if (msg.role == MessageRole.USER) "user" else "assistant",
                "content" to msg.content
            )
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
            sessionStartTime = messages.firstOrNull()?.timestamp ?: System.currentTimeMillis(),
            emotionalScore = emotionalScore
        )
    }

    private fun formatMemoryContext(context: com.companion.cc.domain.model.CompleteMemoryContext): String {
        val sb = StringBuilder()

        // 短期记忆
        if (context.shortTerm.isNotEmpty()) {
            sb.append("【最近对话】\n")
            context.shortTerm.takeLast(5).forEach { memory ->
                sb.append("- $memory\n")
            }
        }

        // 中期记忆
        if (context.midTerm.isNotEmpty()) {
            sb.append("\n【近期总结】\n")
            context.midTerm.forEach { summary ->
                sb.append("- $summary\n")
            }
        }

        return sb.toString()
    }

    /**
     * 获取情感历史时间线数据
     * 从消息记录中提取情感状态变化
     */
    suspend fun getEmotionalTimeline(companionId: String): List<com.companion.cc.ui.chat.components.EmotionalTimelinePoint> {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                val messages = messageRepository.getMessages(userId, companionId, limit = 1000)
                    .first() // 收集 Flow 的第一个值

                // 从消息中采样，构建时间线
                // 每隔 10 条消息采样一次，或者至少间隔 30 分钟
                val timeline = mutableListOf<com.companion.cc.ui.chat.components.EmotionalTimelinePoint>()
                var lastTimestamp = 0L
                val minInterval = 30 * 60 * 1000L // 30 分钟

                messages.forEachIndexed { index, message ->
                    val shouldSample = index % 10 == 0 ||
                                      (message.timestamp - lastTimestamp > minInterval)

                    if (shouldSample && message.emotion != null) {
                        // 从 emotion 字符串解析情感状态
                        val emotionParts = message.emotion.split(",")
                        val mood = emotionParts.getOrNull(0)?.let { moodStr ->
                            try {
                                com.companion.cc.domain.model.Mood.valueOf(moodStr.uppercase())
                            } catch (e: Exception) {
                                com.companion.cc.domain.model.Mood.CALM
                            }
                        } ?: com.companion.cc.domain.model.Mood.CALM

                        // 计算当前情感值（基于消息重要度和时间权重）
                        val baseAffection = 50 + (message.importance - 50) / 2
                        val baseTrust = 50 + (message.importance - 50) / 3
                        val baseInterest = message.importance

                        timeline.add(
                            com.companion.cc.ui.chat.components.EmotionalTimelinePoint(
                                timestamp = message.timestamp,
                                affection = baseAffection,
                                trust = baseTrust,
                                interest = baseInterest,
                                mood = mood
                            )
                        )

                        lastTimestamp = message.timestamp
                    }
                }

                // 如果没有足够的数据，使用当前情感状态作为唯一点
                if (timeline.isEmpty()) {
                    val currentState = emotionalState.value
                    timeline.add(
                        com.companion.cc.ui.chat.components.EmotionalTimelinePoint(
                            timestamp = System.currentTimeMillis(),
                            affection = (currentState.affection * 100).toInt(),
                            trust = 50, // 默认中等信任度
                            interest = 50, // 默认中等兴趣度
                            mood = currentState.mood
                        )
                    )
                }

                timeline.sortedBy { it.timestamp }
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
                    createdAt = System.currentTimeMillis()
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
                    createdAt = System.currentTimeMillis()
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
        viewModelScope.launch {
            settingsManager.saveCompanionAvatar(companionId, avatarUrl)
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
            if (cleanUser.isBlank() || cleanAssistant.isBlank()) return@runCatching

            val caringAbout = when {
                cleanUser.contains("想", true) || cleanUser.contains("希望", true) || cleanUser.contains("担心", true) ->
                    cleanUser.take(90)
                else -> previous.caringAbout
            }
            val unfinished = when {
                cleanAssistant.endsWith("？") || cleanAssistant.endsWith("?") -> cleanAssistant.take(100)
                cleanAssistant.contains("下次") || cleanAssistant.contains("还想") -> cleanAssistant.take(100)
                else -> previous.unfinishedThought
            }
            val lifeThread = when {
                cleanAssistant.contains("读", true) || cleanAssistant.contains("看到") -> cleanAssistant.take(100)
                cleanAssistant.contains("画", true) || cleanAssistant.contains("作品") -> cleanAssistant.take(100)
                cleanAssistant.contains("正在") || cleanAssistant.contains("还没") -> cleanAssistant.take(100)
                else -> previous.lifeThread
            }
            val aftertaste = when {
                cleanUser.contains("谢谢") || cleanUser.contains("喜欢") || cleanUser.contains("想你") -> "被认真回应后有一点开心"
                cleanUser.contains("不想") || cleanUser.contains("别") -> "被拒绝后有一点收住了话"
                cleanUser.endsWith("？") || cleanUser.endsWith("?") -> previous.emotionalAftertaste
                else -> previous.emotionalAftertaste
            }
            val relationshipStage = when {
                previous.relationshipStage == "初识" && cleanUser.length > 12 -> "熟悉"
                (cleanUser.contains("想你") || cleanUser.contains("依赖") || cleanUser.contains("一直在")) -> "亲近"
                cleanUser.contains("别烦") || cleanUser.contains("不想聊") -> "需要修复"
                else -> previous.relationshipStage
            }
            val temperament = customCharacterRepository.getCharacterByIdForUser(userId, companionId)
                ?.let { TemperamentProfile.fromPersonality(it.personality) }
                ?: emotionalEngine.temperamentFor(companionId)
            val transitioned = InnerStateTransition.afterInteraction(
                previous = previous.copy(
                    caringAbout = caringAbout,
                    unfinishedThought = unfinished,
                    scene = previous.scene,
                    lifeThread = lifeThread,
                    emotionalAftertaste = aftertaste,
                    relationshipStage = relationshipStage
                ),
                temperament = temperament,
                emotionalState = emotionalEngine.getEmotionalState(userId, companionId),
                userMessage = cleanUser
            )
            innerStateRepository.save(
                userId,
                companionId,
                SceneContinuityPolicy.update(
                    transitioned,
                    cleanAssistant,
                    action,
                    System.currentTimeMillis(),
                    declaredScene
                )
            )
        }.onFailure { Logger.w("ChatViewModel", "更新角色内在状态失败", it) }
    }

    override fun onCleared() {
        super.onCleared()
        // VoiceManager 会自动清理
    }
}
