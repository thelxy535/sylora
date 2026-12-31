package com.companion.cc.ui.chat

import com.companion.cc.data.group.PublicActivityWindow
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.localBase
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.RecentActivity
import com.companion.cc.domain.character.ResolvedCharacterPrompt
import com.companion.cc.domain.character.CharacterPromptSource
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.manager.*
import com.companion.cc.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime

/**
 * ChatViewModel resolver 集成测试
 *
 * 重点验证：
 * 1. setCharacter 成功解析后缓存配置并失效记忆
 * 2. UnknownCharacterException 设置 CharacterNotFound 错误
 * 3. catalog 返回 null 设置 CharacterNotFound 错误
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelResolverTest {
    private lateinit var viewModel: ChatViewModel
    private lateinit var emotionEngine: com.companion.cc.domain.engine.EmotionalEngine
    private lateinit var characterPromptResolver: CharacterPromptResolver
    private lateinit var replyAssembler: CharacterReplyAssembler
    private lateinit var personalityManager: PersonalityManager
    private lateinit var memoryLayerManager: MemoryLayerManager
    private lateinit var characterCatalog: CharacterCatalog
    private lateinit var streamSendMessageUseCase: com.companion.cc.domain.usecase.StreamSendMessageUseCase
    private lateinit var messageRepository: com.companion.cc.domain.repository.MessageRepository
    private lateinit var visionManager: com.companion.cc.domain.manager.VisionManager
    private lateinit var networkMonitor: com.companion.cc.util.NetworkMonitor
    private lateinit var typingStateManager: TypingStateManager
    private lateinit var applicationScope: TestScope
    private lateinit var history: com.companion.cc.data.repository.ChatHistoryRepository
    private lateinit var groups: com.companion.cc.data.group.GroupStore
    private lateinit var settings: com.companion.cc.data.local.SettingsManager
    private val account = MutableStateFlow("test-user-123")
    private val observed = MutableStateFlow<List<Message>>(emptyList())

    private val localModelId = MutableStateFlow<String?>(null)
    private val testDispatcher = StandardTestDispatcher()
    private val testUserId = "test-user-123"
    private val testCharacterId = "test-char-456"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        characterPromptResolver = mock()
        personalityManager = mock()
        memoryLayerManager = mock()
        characterCatalog = mock()
        streamSendMessageUseCase = mock()
        messageRepository = mock {
            onBlocking { getLatestMessagesOnce(any(), any(), any()) } doReturn emptyList()
            onBlocking { searchMessagesOnce(any(), any(), any(), any()) } doReturn emptyList()
            onBlocking { getProactiveMessagesOnce(any(), any(), any()) } doReturn emptyList()
        }
        history = mock {
            onBlocking { hasDetachedEvidence(any(), any()) } doReturn false
        }
        visionManager = mock {
            onBlocking { analyzeImage(any(), any(), any(), any()) } doReturn VisionAnalysis(environment = "室外")
        }
        networkMonitor = mock {
            on { networkState } doReturn flowOf(com.companion.cc.util.NetworkState.Online)
        }
        typingStateManager = mock {
            on { typingCharacters } doReturn MutableStateFlow(emptySet())
        }
        applicationScope = TestScope(testDispatcher)

        emotionEngine = com.companion.cc.domain.engine.EmotionalEngine()
        val mockSettingsManager = mock<com.companion.cc.data.local.SettingsManager>()
        settings = mockSettingsManager
        whenever(mockSettingsManager.baseUrlFlow).thenReturn(flowOf("https://example.invalid"))
        wheneverBlocking { settings.isConversationMuted(any(), any()) }.thenReturn(true)
        whenever(mockSettingsManager.localModelIdFlow).thenReturn(localModelId)
        whenever(mockSettingsManager.userAvatarFlow).thenReturn(flowOf(null))
        whenever(mockSettingsManager.getCompanionAvatarFlow(any())).thenReturn(flowOf(null))

        groups = mock { onBlocking { privateMemories(any(), any()) } doReturn "" }
        viewModel = ChatViewModel(
            getMessagesUseCase = mock {
                on { invoke(any(), any()) } doReturn observed
            },
            streamSendMessageUseCase = streamSendMessageUseCase,
            detectEmotionUseCase = mock(),
            messageRepository = messageRepository,
            history = history,
            groups = groups,
            physiology = mock { onBlocking { privateCue(any(), any(), any(), any(), any(), anyOrNull(), any()) } doReturn "" },
            memoryManagementUseCase = mock(),
            memoryRepository = mock(),
            captureSettings = mock(),
            memorySourceWriter = mock(),
            reflectionJobScheduler = mock(),
            memoryLayerManager = memoryLayerManager,
            emotionalEngine = emotionEngine,
            personalityManager = personalityManager,
            contextManager = mock {
                on { currentTopics } doReturn MutableStateFlow(emptyList())
                on { conversationRounds } doReturn MutableStateFlow(0)
            },
            voiceManager = mock {
                on { isListening } doReturn MutableStateFlow(false)
            },
            settingsManager = mockSettingsManager,
            networkMonitor = networkMonitor,
            onlineStatusManager = mock(),
            visionManager = visionManager,
            tagDao = mock(),
            timeContextManager = mock {
                onBlocking { getTimeContext(any(), any()) } doReturn TimeContext(
                    currentTime = LocalDateTime.now(),
                    lastInteractionTime = null,
                    intervalDuration = null,
                    todayInteractionCount = 0,
                    weeklyInteractionCount = 0,
                    timePeriod = TimePeriod.AFTERNOON,
                    dayOfWeek = DayOfWeek.MONDAY,
                    isWeekend = false
                )
            },
            eventTracker = mock {
                onBlocking { getEventContext(any(), any()) } doReturn EventContext(
                    recentEvents = emptyList(),
                    messageRhythm = MessageRhythm(
                        recentMessageCount = 0,
                        averageInterval = 0L,
                        isRapidFire = false,
                        isPaused = false,
                        urgencyLevel = UrgencyLevel.NORMAL
                    ),
                    userState = UserState(
                        isActive = true,
                        urgencyLevel = UrgencyLevel.NORMAL,
                        attentionLevel = AttentionLevel.FOCUSED
                    )
                )
            },
            customCharacterRepository = mock(),
            characterCatalog = characterCatalog,
            currentUserProvider = mock {
                onBlocking { requireUserId() } doAnswer { account.value }
                on { userId } doReturn account
            },
            characterPromptResolver = characterPromptResolver,
            typingStateManager = typingStateManager,
            characterReplyAssembler = mock<CharacterReplyAssembler> {
                // 保持旧语义：透传角色 system prompt；若有 onTrace 则回调，模拟真实召回后上报
                onBlocking { assemble(any(), any(), any(), any(), any(), any(), any(), any(), anyOrNull(), anyOrNull()) } doAnswer { invocation ->
                    val base = invocation.getArgument<String>(0)
                    val onTrace = invocation.getArgument<(String) -> Unit>(5)
                    onTrace("trace-1")
                    base
                }
            }.also { replyAssembler = it },
            innerStateRepository = mock {
                onBlocking { load(any(), any()) } doReturn com.companion.cc.domain.character.InnerState(relationshipStage = "初识")
            },
            applicationScope = applicationScope,
            appContext = mock()
        )
        testDispatcher.scheduler.runCurrent()
    }

    /** 供"召回失败"场景使用：让 mock 组装器触发 onRetrievalError。 */
    private fun installFailingRetrievalAssembler() {
        val failingAssembler = mock<com.companion.cc.domain.character.CharacterReplyAssembler> {
            onBlocking { assemble(any(), any(), any(), any(), any(), any(), any(), any(), anyOrNull(), anyOrNull()) } doAnswer { invocation ->
                val base = invocation.getArgument<String>(0)
                val onRetrievalError = invocation.getArgument<(Throwable) -> Unit>(6)
                onRetrievalError(IllegalStateException("retrieval unavailable"))
                base
            }
        }
        val field = ChatViewModel::class.java.getDeclaredField("characterReplyAssembler")
        field.isAccessible = true
        field.set(viewModel, failingAssembler)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `setCharacter - success resolves and caches config`() = runTest(testDispatcher) {
        // 订阅状态流以避免 WhileSubscribed 陷阱
        val job = viewModel.currentCharacter.launchIn(this)

        val mockCharacter = ChatCharacter.Custom(
            id = testCharacterId,
            name = "Test Character",
            avatar = null,
            description = "Test",
            personality = "Test",
            userId = testUserId
        )
        val mockConfig = CompanionConfig(
            id = testCharacterId,
            name = "Test Character",
            emoji = "✨",
            avatar = "",
            enabled = true,
            prompts = Prompts(
                system = "Test system prompt",
                greeting = listOf("Hello"),
                farewell = listOf("Bye"),
                fallback = listOf("Sorry")
            ),
            personality = PersonalityConfig(
                coreTraits = listOf("friendly"),
                background = "Test background",
                speakingStyle = SpeakingStyle(
                    tone = "friendly",
                    vocabularyLevel = "casual",
                    sentenceLength = "medium",
                    useEmoji = true,
                    useExclamation = true,
                    formality = "casual"
                ),
                interests = emptyList(),
                values = emptyList(),
                relationship = Relationship(
                    role = "companion",
                    distance = "moderate",
                    interactionStyle = "caring",
                    addressUser = "you"
                ),
                behaviorPatterns = emptyList()
            ),
            emotionalModel = EmotionalModelConfig(
                defaultMood = Mood.CALM,
                moodStability = 0.7f,
                energyRecoveryRate = 0.1f,
                stressThreshold = 0.7f,
                affectionGrowthRate = 0.05f,
                moodTransitions = emptyMap()
            ),
            memoryPreferences = MemoryPreferences(
                importanceThreshold = 0.5f,
                summaryFrequency = "daily",
                rememberTopics = emptyList(),
                forgetTopics = emptyList()
            ),
            apiParameters = ApiParametersConfig(
                temperature = 0.75f,
                topP = 0.85f,
                maxTokens = 1500
            )
        )
        val mockResolved = ResolvedCharacterPrompt(
            config = mockConfig,
            source = CharacterPromptSource.Custom
        )

        whenever(characterCatalog.getCharacter(testCharacterId)).thenReturn(mockCharacter)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(mockResolved)

        viewModel.setCharacter(testCharacterId)
        runCurrent()
        Thread.sleep(100)
        runCurrent()

        verify(characterPromptResolver).resolve(testCharacterId)
        verify(personalityManager).cacheResolvedConfig(mockConfig)
        verify(memoryLayerManager).invalidateCharacter(testUserId, testCharacterId, clearMidTerm = false)

        job.cancel()
    }

    @Test
    fun `setCharacter - UnknownCharacterException sets CharacterNotFound error`() = runTest(testDispatcher) {
        // 订阅状态流
        val characterJob = viewModel.currentCharacter.launchIn(this)
        val errorJob = viewModel.error.launchIn(this)

        val mockCharacter = ChatCharacter.Custom(
            id = testCharacterId,
            name = "Test",
            avatar = null,
            description = "Test",
            personality = "Test",
            userId = testUserId
        )

        whenever(characterCatalog.getCharacter(testCharacterId)).thenReturn(mockCharacter)
        whenever(characterPromptResolver.resolve(testCharacterId))
            .thenThrow(UnknownCharacterException(testCharacterId))

        viewModel.setCharacter(testCharacterId)
        runCurrent()
        Thread.sleep(100)
        runCurrent()

        val error = viewModel.error.value
        assertEquals(ChatError.CharacterNotFound, error)

        characterJob.cancel()
        errorJob.cancel()
    }

    @Test
    fun `setCharacter - catalog returns null sets CharacterNotFound`() = runTest(testDispatcher) {
        val characterJob = viewModel.currentCharacter.launchIn(this)
        val errorJob = viewModel.error.launchIn(this)

        whenever(characterCatalog.getCharacter(testCharacterId)).thenReturn(null)

        viewModel.setCharacter(testCharacterId)
        runCurrent()
        Thread.sleep(100)
        runCurrent()

        assertEquals(ChatError.CharacterNotFound, viewModel.error.value)

        characterJob.cancel()
        errorJob.cancel()
    }

    @Test
    fun `stopSending preserves partial response and clears runtime flags`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(
                config = testConfig(),
                source = CharacterPromptSource.Custom
            )
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow {
                emit("部分回复")
                kotlinx.coroutines.awaitCancellation()
            }
        )

        viewModel.sendMessage(testCharacterId, "hello")
        advanceUntilIdle()
        viewModel.stopSending()
        advanceUntilIdle()

        assertEquals(
            ChatSendState.Cancelled(testCharacterId, "部分回复"),
            viewModel.sendState.value
        )
        assertFalse(viewModel.isLoading.value)
        assertEquals(null, viewModel.activeStream.value)
        assertTrue(viewModel.messages.value.none { it.role == MessageRole.ASSISTANT })
        verify(typingStateManager).stopTyping(testCharacterId)
    }

    @Test
    fun `stopSending preserves partial image response and clears runtime flags`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(
                config = testConfig(),
                source = CharacterPromptSource.Custom
            )
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow {
                emit("图片部分回复")
                kotlinx.coroutines.awaitCancellation()
            }
        )

        viewModel.sendMessageWithImage(
            testCharacterId,
            "hello",
            android.net.Uri.parse("content://test/image")
        )
        advanceUntilIdle()
        viewModel.stopSending()
        advanceUntilIdle()

        assertEquals(
            ChatSendState.Cancelled(testCharacterId, "图片部分回复"),
            viewModel.sendState.value
        )
        assertFalse(viewModel.isLoading.value)
        assertEquals(null, viewModel.activeStream.value)
        assertTrue(viewModel.messages.value.none { it.role == MessageRole.ASSISTANT })
        verify(typingStateManager).stopTyping(testCharacterId)
    }

    @Test
    fun `local mode blocks images before vision or text transmission`() = runTest(testDispatcher) {
        localModelId.value = "local"
        viewModel.sendMessageWithImage(testCharacterId, "照片", android.net.Uri.parse("content://test/image"))
        advanceUntilIdle()
        assertTrue(viewModel.error.value is ChatError.ConfigError)
        assertFalse(viewModel.isLoading.value)
        verifyNoInteractions(visionManager, streamSendMessageUseCase)
    }

    @Test
    fun `image stream failure reports retryable state and clears runtime flags`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(
                config = testConfig(),
                source = CharacterPromptSource.Custom
            )
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow {
                throw IllegalStateException("service unavailable")
            }
        )

        viewModel.sendMessageWithImage(
            testCharacterId,
            "hello",
            android.net.Uri.parse("content://test/image")
        )
        advanceUntilIdle()

        assertEquals(
            ChatSendState.RetryableFailure(
                companionId = testCharacterId,
                partialResponse = "",
                message = "service unavailable"
            ),
            viewModel.sendState.value
        )
        assertFalse(viewModel.isLoading.value)
        assertEquals(null, viewModel.activeStream.value)
        assertTrue(viewModel.messages.value.none { it.role == MessageRole.ASSISTANT })
        verify(typingStateManager).stopTyping(testCharacterId)
    }

    @Test
    fun `image retry reuses the original URI and persisted user message`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(testConfig(), CharacterPromptSource.Custom)
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(personalityManager.adjustResponse(any(), any())).thenAnswer { it.getArgument(0) }
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow { throw IllegalStateException("temporary failure") },
            flowOf("reply")
        )
        val imageUri = android.net.Uri.parse("content://test/original-image")

        viewModel.sendMessageWithImage(testCharacterId, "请描述", imageUri)
        advanceUntilIdle()

        assertTrue(viewModel.sendState.value is ChatSendState.RetryableFailure)
        assertEquals(1, viewModel.messages.value.count { it.role == MessageRole.USER })

        val afterFirst = emotionEngine.getEmotionalState(testUserId, testCharacterId)
        assertTrue(afterFirst.energy < EmotionalState.default().energy)
        viewModel.retryLastMessage()
        advanceUntilIdle()

        assertEquals(afterFirst, emotionEngine.getEmotionalState(testUserId, testCharacterId))
        assertEquals(ChatSendState.Idle, viewModel.sendState.value)
        assertEquals(1, viewModel.messages.value.count { it.role == MessageRole.USER })
        assertEquals(1, viewModel.messages.value.count { it.role == MessageRole.ASSISTANT })
        verify(visionManager, org.mockito.kotlin.times(2)).analyzeImage(
            org.mockito.kotlin.eq(imageUri),
            org.mockito.kotlin.eq("请描述"),
            any<List<String>>(),
            org.mockito.kotlin.eq(testCharacterId)
        )
        val savedMessages = org.mockito.kotlin.argumentCaptor<Message>()
        verify(messageRepository, org.mockito.kotlin.times(2)).saveMessage(savedMessages.capture())
        val savedUsers = savedMessages.allValues.filter { it.role == MessageRole.USER }
        assertEquals(imageUri.toString(), savedUsers.single().imageUrl)
        assertEquals(afterFirst.mood.name.lowercase(), savedUsers.single().emotion)
    }

    @Test
    fun `empty image assistant response is not persisted`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(testConfig(), CharacterPromptSource.Custom)
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.emptyFlow()
        )

        viewModel.sendMessageWithImage(
            testCharacterId,
            "看一下这张图",
            android.net.Uri.parse("content://test/image")
        )
        advanceUntilIdle()

        assertTrue(viewModel.messages.value.none { it.role == MessageRole.ASSISTANT })
        assertTrue(viewModel.sendState.value is ChatSendState.RetryableFailure)
        org.mockito.kotlin.verify(messageRepository, org.mockito.kotlin.never()).saveMessage(
            argThat { role == MessageRole.ASSISTANT }
        )
    }

    @Test
    fun `successful retrieval exposes its trace for inspection`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(testConfig(), CharacterPromptSource.Custom)
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("reply"))

        viewModel.sendMessage(testCharacterId, "hello")
        advanceUntilIdle()

        assertEquals(
            MemoryRetrievalTraceReference(testUserId, testCharacterId, "trace-1"),
            viewModel.latestMemoryRetrievalTrace.value
        )
    }

    @Test
    fun `memory retrieval failure keeps chat request usable and exposes diagnostic warning`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(
                config = testConfig(),
                source = CharacterPromptSource.Custom
            )
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.emptyFlow()
        )
        installFailingRetrievalAssembler()

        viewModel.sendMessage(testCharacterId, "hello")
        advanceUntilIdle()

        assertEquals(
            ChatError.UnknownError(
                message = "Memory retrieval unavailable: retrieval unavailable",
                userMessage = "长期记忆暂不可用，本次回复未使用长期记忆",
                canRetry = false
            ),
            viewModel.error.value
        )
        verify(streamSendMessageUseCase)(any(), any(), any(), any(), any())
    }

    @Test
    fun `empty assistant response stays out of history and retry reuses the user message`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(testConfig(), CharacterPromptSource.Custom)
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(personalityManager.adjustResponse(any(), any())).thenAnswer { it.getArgument(0) }
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.emptyFlow(),
            flowOf("reply")
        )

        viewModel.sendMessage(testCharacterId, "hello")
        advanceUntilIdle()

        assertTrue(viewModel.messages.value.none { it.role == MessageRole.ASSISTANT })
        assertTrue(viewModel.error.value?.canRetry == true)
        assertTrue(viewModel.sendState.value is ChatSendState.RetryableFailure)
        org.mockito.kotlin.verify(messageRepository).saveMessage(argThat { role == MessageRole.USER })
        org.mockito.kotlin.verify(messageRepository, org.mockito.kotlin.never()).saveMessage(
            argThat { role == MessageRole.ASSISTANT }
        )

        val afterFirst = emotionEngine.getEmotionalState(testUserId, testCharacterId)
        assertTrue(afterFirst.energy < EmotionalState.default().energy)
        viewModel.retryLastMessage()
        advanceUntilIdle()

        assertEquals(afterFirst, emotionEngine.getEmotionalState(testUserId, testCharacterId))
        assertEquals(ChatSendState.Idle, viewModel.sendState.value)
        assertEquals(1, viewModel.messages.value.count { it.role == MessageRole.USER })
        assertEquals(1, viewModel.messages.value.count { it.role == MessageRole.ASSISTANT })
        org.mockito.kotlin.verify(messageRepository, org.mockito.kotlin.times(1)).saveMessage(
            argThat { role == MessageRole.USER }
        )
        org.mockito.kotlin.verify(messageRepository, org.mockito.kotlin.times(1)).saveMessage(
            argThat { role == MessageRole.ASSISTANT }
        )
    }

    @Test
    fun `successful text send returns to idle and clears loading`() = runTest(testDispatcher) {
        whenever(networkMonitor.isOnline()).thenReturn(true)
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(
            ResolvedCharacterPrompt(testConfig(), CharacterPromptSource.Custom)
        )
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        )
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("prompt")
        whenever(personalityManager.adjustResponse(any(), any())).thenAnswer { it.getArgument(0) }
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("reply"))

        viewModel.sendMessage(testCharacterId, "hello")
        advanceUntilIdle()

        assertEquals(ChatSendState.Idle, viewModel.sendState.value)
        assertFalse(viewModel.isLoading.value)
    }
    @Test fun `local prompts keep custom instructions and use the built in persona without examples`() {
        val memory = CompleteMemoryContext(emptyList(), emptyList(), emptyList())
        val custom = ResolvedCharacterPrompt(testConfig())
        assertTrue(custom.localBase(memory).contains(custom.config.prompts.system))
        val builtIn = custom.copy(source = CharacterPromptSource.BuiltIn).localBase(memory)
        assertTrue(builtIn.contains("Test background"))
        assertTrue(builtIn.contains("friendly"))
        assertFalse(builtIn.contains(custom.config.prompts.system))
    }

    private suspend fun prepareGeneration() {
        whenever(characterPromptResolver.resolve(testCharacterId)).thenReturn(ResolvedCharacterPrompt(testConfig()))
        whenever(memoryLayerManager.getMemoryContext(any(), any())).thenReturn(
            CompleteMemoryContext(emptyList(), emptyList(), emptyList()))
        whenever(personalityManager.generateSystemPrompt(any(), any(), any())).thenReturn("base")
        whenever(personalityManager.adjustResponse(any(), any())).thenAnswer { it.getArgument(0) }
    }

    @Test fun `immediate stop retains the input and retry does not duplicate it`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("回答"))
        assertTrue(viewModel.sendMessage(testCharacterId, "第一次输入"))
        viewModel.stopSending()
        advanceUntilIdle()
        assertFalse(viewModel.isLoading.value)
        assertEquals("第一次输入", viewModel.failedDraft.value?.text)
        verify(messageRepository, never()).saveMessage(argThat { role == MessageRole.ASSISTANT })
        viewModel.retryLastMessage()
        advanceUntilIdle()
        val saved = argumentCaptor<Message>()
        verify(messageRepository, times(2)).saveMessage(saved.capture())
        assertEquals(listOf("第一次输入", "回答"), saved.allValues.map { it.content })
        assertNull(viewModel.failedDraft.value)
    }

    @Test fun `burst while streaming cancels speculation and commits only one full answer`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow { emit("过时回答"); kotlinx.coroutines.awaitCancellation() }, flowOf("新回答"))
        assertTrue(viewModel.sendMessage(testCharacterId, "周五"))
        assertTrue(viewModel.sendMessage(testCharacterId, "去公园"))
        advanceUntilIdle()
        assertEquals("过时回答", viewModel.activeStream.value?.text)
        assertTrue(viewModel.sendMessage(testCharacterId, "改成周六"))
        advanceUntilIdle()
        val saved = argumentCaptor<Message>()
        verify(messageRepository, times(4)).saveMessage(saved.capture())
        assertEquals(listOf("周五", "去公园", "改成周六", "新回答"), saved.allValues.map { it.content })
        assertTrue(saved.allValues.zipWithNext().all { (a, b) -> a.timestamp < b.timestamp })
        val calls = argumentCaptor<List<Map<String, String>>>()
        verify(streamSendMessageUseCase, times(2)).invoke(any(), calls.capture(), any(), any(), any())
        assertEquals("周五\n去公园\n改成周六", calls.lastValue.single()["content"])
        verify(settings).isConversationMuted(testUserId, testCharacterId)
    }

    @Test fun `account change cancels generation and isolates drafts and retry state`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.flow { emit("片段"); kotlinx.coroutines.awaitCancellation() })
        viewModel.saveDraft(testCharacterId, "私密草稿")
        viewModel.sendMessage(testCharacterId, "原账号消息")
        advanceUntilIdle()
        assertEquals("片段", viewModel.activeStream.value?.text)
        account.value = "other"
        advanceUntilIdle()
        assertTrue(viewModel.messages.value.isEmpty())
        assertNull(viewModel.activeStream.value)
        assertNull(viewModel.failedDraft.value)
        assertEquals("", viewModel.getDraft(testCharacterId))
        verify(messageRepository).saveMessage(argThat { role == MessageRole.USER && userId == testUserId })
        account.value = testUserId
        advanceUntilIdle()
        assertEquals("私密草稿", viewModel.getDraft(testCharacterId))
        viewModel.clearDraft(testCharacterId)
    }

    @Test fun `editing builds only from strict prefix and replaces after successful retry`() = runTest(testDispatcher) {
        prepareGeneration()
        val row = Message("old", testUserId, testCharacterId, MessageRole.USER, "旧计划", 10)
        val prefix = row.copy(id = "before", content = "之前", timestamp = 1, role = MessageRole.ASSISTANT)
        val tail = row.copy(id = "tail", content = "过期后续", timestamp = 12, role = MessageRole.ASSISTANT)
        viewModel.loadMessages(testCharacterId)
        runCurrent()
        whenever(history.around(testUserId, testCharacterId, row.id)).thenReturn(listOf(prefix, row, tail))
        viewModel.locate(row.id)
        runCurrent()
        whenever(history.before(row, 100)).thenReturn(listOf(prefix))
        whenever(messageRepository.getLatestMessagesOnce(testUserId, testCharacterId, 1)).thenReturn(listOf(tail))
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            kotlinx.coroutines.flow.emptyFlow(), flowOf("新回复"))
        assertTrue(viewModel.editMessage(row.id, "新计划", testCharacterId))
        advanceUntilIdle()
        verify(history, never()).replace(any(), any(), any())
        assertEquals("新计划", viewModel.failedDraft.value?.text)
        viewModel.retryLastMessage()
        advanceUntilIdle()
        val replacement = argumentCaptor<List<Message>>()
        verify(history).replace(eq(row), eq(tail.id), replacement.capture())
        assertEquals(listOf("新计划", "新回复"), replacement.firstValue.map { it.content })
        val context = argumentCaptor<List<Map<String, String>>>()
        verify(streamSendMessageUseCase, times(2)).invoke(any(), context.capture(), any(), any(), any())
        assertEquals(listOf("之前", "新计划"), context.lastValue.map { it["content"] })
        verify(memoryLayerManager, never()).getMemoryContext(any(), any())
    }

    @Test fun `search replaces a pending keyword and clears results on account change`() = runTest(testDispatcher) {
        viewModel.loadMessages(testCharacterId)
        runCurrent()
        val hit = Message("found", testUserId, testCharacterId, MessageRole.USER, "新查询", 1)
        whenever(history.search(testUserId, testCharacterId, "新查询", 0, 41)).thenReturn(listOf(hit))
        viewModel.searchMessages("旧查询")
        advanceTimeBy(100)
        viewModel.searchMessages("新查询")
        advanceUntilIdle()
        assertEquals(listOf(hit), viewModel.searchResults.value)
        assertFalse(viewModel.isSearching.value)
        verify(history, never()).search(any(), any(), eq("旧查询"), any(), any())
        account.value = "other"
        advanceUntilIdle()
        assertTrue(viewModel.searchResults.value.isEmpty())
    }

    @Test fun `immediate switch from group rejects a conflicting status before it reaches private history`() = runTest(testDispatcher) {
        prepareGeneration()
        val plan = RecentActivity.fromReply("准备去食堂吃饭", System.currentTimeMillis() - 15_000)
        whenever(groups.recentActivity(eq(testUserId), eq(testCharacterId), any())).thenReturn(PublicActivityWindow(requireNotNull(plan)))
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(
            flowOf("我正在", "健身。"), flowOf("我还在去食堂的路上。"))
        viewModel.sendMessage(testCharacterId, "你现在在干什么？")
        advanceUntilIdle()
        verify(streamSendMessageUseCase, times(1)).invoke(any(), any(), any(), any(), any())
        verify(messageRepository, never()).saveMessage(argThat { role == MessageRole.ASSISTANT })
        assertTrue(viewModel.error.value?.userMessage.orEmpty().contains("活动进度冲突"))
        viewModel.retryLastMessage()
        advanceUntilIdle()
        val saved = argumentCaptor<Message>()
        verify(messageRepository, times(2)).saveMessage(saved.capture())
        assertEquals(listOf("你现在在干什么？", "我还在去食堂的路上。"), saved.allValues.map { it.content })
    }

    @Test fun `non status followup checks continuation from the speakers later private action`() = runTest(testDispatcher) {
        prepareGeneration()
        val at = System.currentTimeMillis() - 40_000
        val plan = requireNotNull(RecentActivity.fromReply("我们准备去食堂吃饭然后拍银杏。", at))
            .advance(requireNotNull(RecentActivity.fromReply("我在去食堂的路上。", at + 10_000)))
        whenever(groups.recentActivity(eq(testUserId), eq(testCharacterId), any())).thenReturn(PublicActivityWindow(plan))
        val stale = Message("stale", testUserId, testCharacterId, MessageRole.ASSISTANT, "我正在上课。", at + 5_000)
        val queue = stale.copy(id = "queue", timestamp = at + 20_000, content = "好呀。", action = "我在排队。")
        whenever(messageRepository.getLatestMessagesOnce(testUserId, testCharacterId, 100)).thenReturn(listOf(
            stale, stale.copy(id = "tie", timestamp = plan.updatedAt), queue,
            stale.copy(id = "user", timestamp = at + 21_000, role = MessageRole.USER),
            stale.copy(id = "proactive", timestamp = at + 22_000, origin = "proactive"),
            stale.copy(id = "wrong-user", userId = "other", timestamp = at + 22_100),
            stale.copy(id = "wrong-character", companionId = "other", timestamp = at + 22_200),
            stale.copy(id = "ack", timestamp = at + 23_000, content = "嗯。")
        ))
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("一转眼", "四五小时都过去了。"))
        viewModel.sendMessage(testCharacterId, "讲个笑话吧。")
        advanceUntilIdle()

        val projection = argumentCaptor<RecentActivity>()
        verify(replyAssembler).assemble(any(), any(), any(), any(), any(), any(), any(), any(), projection.capture(), org.mockito.kotlin.isNull())
        val state = projection.firstValue
        assertEquals(at, state.at)
        assertEquals(queue.timestamp, state.updatedAt)
        val hint = state.guidance(at + 40_000)
        assertTrue("正在排队。未说明排队目的" in hint && "拍照" in hint && "同行者" in hint)
        verify(streamSendMessageUseCase).invoke(any(), any(), any(), any(), any())
        assertTrue(viewModel.error.value?.userMessage.orEmpty().contains("活动进度冲突"))
        verify(messageRepository, never()).saveMessage(argThat { role == MessageRole.ASSISTANT })
    }

    @Test fun `group memory is a scoped quote and is not copied into private history`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(groups.privateMemories(testUserId, testCharacterId)).thenReturn("露营群 · 小璨：周六去湖边")
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("好呀"))
        viewModel.sendMessage(testCharacterId, "周六的安排呢？")
        advanceUntilIdle()
        val sent = argumentCaptor<List<Map<String, String>>>()
        verify(streamSendMessageUseCase).invoke(any(), sent.capture(), any(), any(), any())
        val last = sent.firstValue.last()
        assertEquals("user", last["role"])
        assertTrue(last.getValue("content").contains("露营群 · 小璨：周六去湖边"))
        assertTrue(last.getValue("content").endsWith("周六的安排呢？"))
        verify(messageRepository).saveMessage(argThat { role == MessageRole.USER && content == "周六的安排呢？" })
    }

    @Test fun `a failed group memory read never blocks private replies`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(groups.privateMemories(testUserId, testCharacterId)).thenThrow(android.database.sqlite.SQLiteException())
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("可以"))
        viewModel.sendMessage(testCharacterId, "换个话题吧")
        advanceUntilIdle()
        val sent = argumentCaptor<List<Map<String, String>>>()
        verify(streamSendMessageUseCase).invoke(any(), sent.capture(), any(), any(), any())
        assertEquals("换个话题吧", sent.firstValue.last()["content"])
        assertEquals("可以", viewModel.messages.value.last().content)
    }

    @Test fun `detached evidence bypasses cached summaries and long term recall`() = runTest(testDispatcher) {
        prepareGeneration()
        whenever(history.hasDetachedEvidence(testUserId, testCharacterId)).thenReturn(true)
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(flowOf("可见路径"))
        viewModel.sendMessage(testCharacterId, "继续")
        advanceUntilIdle()
        verify(memoryLayerManager, never()).getMemoryContext(any(), any())
        verifyNoInteractions(groups)
        assertNull(viewModel.latestMemoryRetrievalTrace.value)
        assertEquals("可见路径", viewModel.messages.value.last().content)
    }

    @Test fun `regenerate only sends the preceding burst even if Room refreshes during a stream`() = runTest(testDispatcher) {
        prepareGeneration()
        val first = Message("one", testUserId, testCharacterId, MessageRole.USER, "海边", 10)
        val second = first.copy(id = "two", content = "改成山里")
        val answer = first.copy(id = "answer", role = MessageRole.ASSISTANT, content = "旧回答", timestamp = 11)
        val suffix = first.copy(id = "later", content = "后续消息", timestamp = 12)
        viewModel.loadMessages(testCharacterId)
        runCurrent()
        whenever(history.around(testUserId, testCharacterId, answer.id)).thenReturn(listOf(first, second, answer, suffix))
        viewModel.locate(answer.id)
        runCurrent()
        whenever(history.before(answer, 100)).thenReturn(listOf(first, second))
        whenever(messageRepository.getLatestMessagesOnce(testUserId, testCharacterId, 1)).thenReturn(listOf(suffix))
        whenever(streamSendMessageUseCase(any(), any(), any(), any(), any())).thenReturn(kotlinx.coroutines.flow.flow {
            emit("新")
            observed.value = listOf(first, second, answer, suffix)
            kotlinx.coroutines.yield()
            emit("回答")
        })
        viewModel.regenerate(answer.id)
        advanceUntilIdle()
        val calls = argumentCaptor<List<Map<String, String>>>()
        verify(streamSendMessageUseCase).invoke(any(), calls.capture(), any(), any(), any())
        assertEquals("海边\n改成山里", calls.firstValue.single()["content"])
        val replacement = argumentCaptor<List<Message>>()
        verify(history).replace(eq(answer), eq(suffix.id), replacement.capture())
        assertEquals("新回答", replacement.firstValue.single().content)
    }

    private fun testConfig() = CompanionConfig(
        id = testCharacterId,
        name = "Test Character",
        emoji = "✨",
        avatar = "",
        enabled = true,
        prompts = Prompts(
            system = "Test system prompt",
            greeting = listOf("Hello"),
            farewell = listOf("Bye"),
            fallback = listOf("Sorry")
        ),
        personality = PersonalityConfig(
            coreTraits = listOf("friendly"),
            background = "Test background",
            speakingStyle = SpeakingStyle(
                tone = "friendly",
                vocabularyLevel = "casual",
                sentenceLength = "medium",
                useEmoji = true,
                useExclamation = true,
                formality = "casual"
            ),
            interests = emptyList(),
            values = emptyList(),
            relationship = Relationship(
                role = "companion",
                distance = "moderate",
                interactionStyle = "caring",
                addressUser = "you"
            ),
            behaviorPatterns = emptyList()
        ),
        emotionalModel = EmotionalModelConfig(
            defaultMood = Mood.CALM,
            moodStability = 0.7f,
            energyRecoveryRate = 0.1f,
            stressThreshold = 0.7f,
            affectionGrowthRate = 0.05f,
            moodTransitions = emptyMap()
        ),
        memoryPreferences = MemoryPreferences(
            importanceThreshold = 0.5f,
            summaryFrequency = "daily",
            rememberTopics = emptyList(),
            forgetTopics = emptyList()
        ),
        apiParameters = ApiParametersConfig(
            temperature = 0.75f,
            topP = 0.85f,
            maxTokens = 1500
        )
    )
}
