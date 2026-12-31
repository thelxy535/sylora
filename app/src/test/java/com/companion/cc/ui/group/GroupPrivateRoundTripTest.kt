package com.companion.cc.ui.group

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.withTransaction
import okio.buffer
import com.companion.cc.data.character.DefaultCharacterCatalog
import com.companion.cc.data.character.DefaultCharacterPromptResolver
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.CompanionConfigLoader
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.data.local.repository.MemorySourceWriter
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.api.StreamChatService
import com.companion.cc.data.remote.model.ChatRequest
import com.companion.cc.data.repository.ChatHistoryRepository
import com.companion.cc.data.repository.MessageRepositoryImpl
import com.companion.cc.domain.character.CharacterBookEngine
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.group.GroupResponder
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.manager.ContextManager
import com.companion.cc.domain.manager.EventTracker
import com.companion.cc.domain.manager.MemoryLayerManager
import com.companion.cc.domain.manager.MidTermMemoryManager
import com.companion.cc.domain.manager.PersonalityManager
import com.companion.cc.domain.manager.TypingStateManager
import com.companion.cc.domain.memory.MemoryRetrievalService
import com.companion.cc.domain.model.CloudConfig
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.LocalModelRepository
import com.companion.cc.domain.usecase.GetMessagesUseCase
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import com.companion.cc.ui.chat.ChatSendState
import com.companion.cc.ui.chat.ChatViewModel
import com.companion.cc.util.NetworkState
import com.google.gson.Gson
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class GroupPrivateRoundTripTest {
    private val sunny = character("sun", "青柚", "先照顾对方的感受，再用轻快的短句回答", 0.9f)
    private val quiet = character("ink", "瓷墨", "习惯先核对细节，再平静地给出判断", 0.2f)
    private val plan = "我和瓷墨准备去食堂吃饭。群内便签是苔邮筒。"
    private val photo = "我拍了一张路边的银杏。"
    private val question = "你现在到哪了？私聊暗号是铜铃七。"
    private val privateAnswer = "我在排队。只告诉你，袖口别着纸鹤扣。"
    private val progress = "我刚拿到饭，等吃完再聊。"

    private fun <T> withScene(
        replies: List<List<String>>, databaseName: String? = null, existingRoom: String? = null,
        clock: java.time.Clock = java.time.Clock.systemDefaultZone(),
        probe: V3Probe? = null, interrupted: Set<Int> = emptySet(),
        pause: SsePause? = null, base: String = BASE, model: String = MODEL, play: suspend Scene.() -> T
    ): T = runBlocking {
        // The ViewModels and the test share one serial main loop. Room and the SSE reader keep
        // their production dispatchers; wait on observable state, not scheduler or thread sleeps.
        Dispatchers.setMain(coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)
        val context = RuntimeEnvironment.getApplication()
        val db = (if (databaseName == null) Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            else Room.databaseBuilder(context, AppDatabase::class.java, databaseName)).allowMainThreadQueries().build()
        val app = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val stores = GroupStore(db, clock)
        val messages = MessageRepositoryImpl(db.messageDao())
        val characters = CustomCharacterRepository(db.customCharacterDao())
        val users = object : CurrentUserProvider {
            override val userId = MutableStateFlow(OWNER)
            override suspend fun requireUserId() = OWNER
        }
        val settings = mock<SettingsManager> {
            on { localModelIdFlow } doReturn MutableStateFlow<String?>(null)
            on { cloudConfigFlow } doReturn flowOf(CloudConfig("synthetic-offline", base, model))
            on { baseUrlFlow } doReturn flowOf(base)
            on { userAvatarFlow } doReturn flowOf(null)
            onBlocking { isConversationMuted(any(), any()) } doReturn true
        }
        val loader = mock<CompanionConfigLoader> { on { getEnabledCompanions() } doReturn emptyList() }
        val catalog = DefaultCharacterCatalog(users, characters, loader, mock())
        val resolver = DefaultCharacterPromptResolver(loader, users, characters)
        val gson = Gson()
        val wire = OfflineSse(gson, replies, interrupted, pause)
        val models = mock<LocalModelRepository>()
        val engine = mock<LocalInferenceEngine>()
        val api = mock<SiliconFlowApi>()
        val router = TextGenerationRouter(settings, models, engine, StreamChatService(probe?.client ?: wire.client, gson), api)
        val physiology = com.companion.cc.data.character.PhysiologyHistory(db)
        val group = GroupViewModel(users, stores, catalog, GroupResponder(resolver, catalog, router, physiology, clock), settings)
        val events = EventTracker(db.userEventDao(), gson)
        val personalities = PersonalityManager(loader, events)
        val emotion = EmotionalEngine()
        val inner = InnerStateRepository(settings, gson)
        val memory = MemoryRepository(db, db.memorySourceDao(), db.memoryReviewDao(), db.memoryNodeDao(),
            db.memoryEvidenceDao(), db.memoryVersionDao(), db.memoryRelationDao(), db.memoryRetrievalDao())
        val chat = ChatViewModel(
            getMessagesUseCase = GetMessagesUseCase(messages), streamSendMessageUseCase = StreamSendMessageUseCase(router),
            detectEmotionUseCase = mock(), messageRepository = messages, history = ChatHistoryRepository(db.messageDao()),
            groups = stores, physiology = physiology, memoryManagementUseCase = mock(), memoryRepository = memory, captureSettings = mock(),
            memorySourceWriter = MemorySourceWriter(db.memorySourceDao()), reflectionJobScheduler = mock(),
            memoryLayerManager = MemoryLayerManager(messages, MidTermMemoryManager(messages), personalities),
            emotionalEngine = emotion, personalityManager = personalities, contextManager = ContextManager(),
            voiceManager = mock { on { isListening } doReturn MutableStateFlow(false) }, settingsManager = settings,
            networkMonitor = mock { on { networkState } doReturn flowOf(NetworkState.Online) },
            onlineStatusManager = mock(), visionManager = mock(), tagDao = db.tagDao(), timeContextManager = mock(),
            eventTracker = events, customCharacterRepository = characters, characterCatalog = catalog,
            currentUserProvider = users, characterPromptResolver = resolver,
            typingStateManager = TypingStateManager(),
            characterReplyAssembler = CharacterReplyAssembler(MemoryRetrievalService(memory), emotion, characters,
                CharacterBookEngine(), messages, mock(), inner, personalities, mock(), clock), innerStateRepository = inner,
            applicationScope = app, appContext = context, clock = clock
        )
        try {
            withTimeout(if (probe?.offline == false) 45_000L * probe.stage.limit else 45_000L) {
                val id = existingRoom ?: run {
                    characters.saveCharacter(sunny)
                    characters.saveCharacter(quiet)
                    stores.create(OWNER, ROOM, listOf(sunny.id, quiet.id), GroupMode.CHAT)
                }
                group.ui.first { it.ready && it.rooms.any { room -> room.id == id } && it.characters.size == 2 }
                group.select(id)
                val groupVisible = mutableListOf<String>()
                val privateVisible = mutableListOf<String>()
                // Eager observers also see transient stream values that disappear by turn completion.
                app.launch(Dispatchers.Unconfined) { group.ui.collect { if (it.partial.isNotEmpty()) {
                    groupVisible += it.partial
                    if (it.partial.isNotBlank()) probe?.samples?.lastOrNull()?.visible()
                } } }
                app.launch(Dispatchers.Unconfined) { chat.activeStream.collect { state ->
                    state?.text?.takeIf { it.isNotEmpty() }?.let { text ->
                        privateVisible += text
                        if (text.isNotBlank()) probe?.samples?.lastOrNull()?.visible()
                    }
                } }
                Scene(db, stores, messages, id, group, chat, wire, groupVisible, privateVisible, settings).play().also {
                    assertTrue(wire.calls.all { it.url == "${base}chat/completions" && it.method == "POST" &&
                        it.body.model == model && it.body.stream })
                    verifyNoInteractions(models, engine, api)
                }
            }
        } finally {
            group.viewModelScope.coroutineContext.job.cancelAndJoin()
            chat.viewModelScope.coroutineContext.job.cancelAndJoin()
            app.coroutineContext.job.cancelAndJoin()
            db.close()
            Dispatchers.resetMain()
        }
    }

    private inner class Scene(
        val db: AppDatabase, val stores: GroupStore, val messages: MessageRepositoryImpl, val id: String,
        val group: GroupViewModel, val chat: ChatViewModel, val wire: OfflineSse,
        val groupVisible: MutableList<String>, val privateVisible: MutableList<String>, val settings: SettingsManager
    ) {
        suspend fun groupSend(text: String) {
            group.draft(text)
            group.send()
            group.ui.first { !it.generating }
        }
        suspend fun groupContinue() {
            group.target(sunny.id)
            group.send(continueOnly = true)
            group.ui.first { !it.generating }
        }
        suspend fun rows() = stores.lines(OWNER, id, 30).first()
        suspend fun privateRows() = messages.getLatestMessagesOnce(OWNER, sunny.id)
        suspend fun openPrivate() {
            group.select(null)
            chat.setCharacter(sunny.id)
            chat.currentCharacter.first { it?.id == sunny.id }
        }
        suspend fun reopenGroup() {
            val latest = rows().lastOrNull()?.id
            group.select(id)
            group.ui.first { it.room?.id == id && it.lines.lastOrNull()?.id == latest }
        }
        fun assertGroupSuccess() = assertNull(group.ui.value.error)
    }

    @Test fun mealPlanSurvivesAnIncidentalPhotoAcrossPrivateAndGroupSends() = withScene(listOf(
        listOf(plan), listOf("我正在看书。"), listOf(photo),
        listOf("已经回宿舍", "修图了。"), listOf(privateAnswer),
        listOf("我还没", "出门。"), listOf(progress)
    )) {
        groupSend("@青柚 你们有什么安排？")
        assertGroupSuccess()
        assertEquals(listOf(null, sunny.id), rows().map { it.senderId })
        groupSend("@瓷墨 在做什么？")
        assertGroupSuccess()
        groupSend("@青柚 路上看到什么了？")
        assertGroupSuccess()
        val opening = rows()
        assertEquals(listOf(sunny.id to plan, quiet.id to "我正在看书。", sunny.id to photo),
            opening.filter { it.senderId != null }.map { it.senderId to it.text })
        assertTrue(opening.none { it.remembered })
        assertEquals(3, wire.calls.size)
        assertTrue(photo in groupVisible)

        openPrivate()
        // Advance the fixture, not the machine clock: the meal declaration is now 30s
        // old, the separate photo update 10s old. All texts and authors came from sends.
        db.openHelper.writableDatabase.execSQL(
            "UPDATE group_lines SET createdAt = ? + seq * 5000 WHERE roomId = ?",
            arrayOf(System.currentTimeMillis() - 40_000L, id)
        )
        assertTrue(chat.sendMessage(sunny.id, question))
        chat.isLoading.first { !it }
        assertTrue(chat.sendState.value is ChatSendState.RetryableFailure)
        assertTrue(chat.error.value?.userMessage.orEmpty().contains("活动进度冲突"))
        assertTrue(privateVisible.isEmpty())
        assertEquals(listOf(MessageRole.USER to question), privateRows().map { it.role to it.content })
        assertEquals(4, wire.calls.size) // no automatic paid retry

        chat.retryLastMessage()
        chat.isLoading.first { !it }
        assertEquals(ChatSendState.Idle, chat.sendState.value)
        assertTrue(privateAnswer in privateVisible)
        assertEquals(listOf(MessageRole.USER to question, MessageRole.ASSISTANT to privateAnswer),
            privateRows().map { it.role to it.content })
        assertEquals(5, wire.calls.size)
        for (call in wire.calls.subList(3, 5)) {
            assertDeparture(call.system)
            assertPersona(call, sunny, quiet)
            assertTrue(question in call.text)
            for (forbidden in listOf(quiet.name, ROOM, "苔邮筒", "银杏", "食堂吃饭", "我正在看书。")) {
                assertFalse("private prompt exposed $forbidden", forbidden in call.text)
            }
        }

        reopenGroup()
        groupVisible.clear()
        val back = "@青柚 你到哪里了？"
        groupSend(back)
        assertTrue(group.ui.value.error.orEmpty().contains("活动进度冲突"))
        assertTrue(groupVisible.isEmpty())
        assertEquals(opening.map { it.text } + back, rows().map { it.text })
        assertEquals(6, wire.calls.size)
        groupContinue() // explicit user action; no duplicate user row
        assertGroupSuccess()
        assertTrue(progress in groupVisible)
        assertEquals(opening.map { it.text } + listOf(back, progress), rows().map { it.text })
        assertEquals(sunny.id, rows().last().senderId)
        assertEquals(7, wire.calls.size)
        for (call in wire.calls.takeLast(2)) {
            assertDeparture(call.system)
            assertTrue(photo in call.text && back in call.text)
            assertFalse("铜铃七" in call.text || "纸鹤扣" in call.text)
        }
        for (index in listOf(0, 2, 5, 6)) assertPersona(wire.calls[index], sunny, quiet)
        assertPersona(wire.calls[1], quiet, sunny)
    }

    @Test fun privateMealProgressCannotChangePublicRequestsOrTheirDisposition() {
        // Each arm gets a fresh Room database, account-scoped stores, both VMs and transport.
        val control = planOnlyGroup(privateMeal = false)
        val withPrivateMeal = planOnlyGroup(privateMeal = true)
        assertEquals("group requests, visible replies, validation and saved history must match", control, withPrivateMeal)
    }

    private data class PublicTurn(
        val url: String, val method: String, val requestJson: String,
        val error: String?, val visible: List<String>, val history: List<Pair<String?, String>>
    )

    private fun planOnlyGroup(privateMeal: Boolean): List<PublicTurn> {
        val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-09-01T04:00:00Z"),
            java.time.ZoneId.of("Asia/Shanghai"))
        val declaration = "我准备去食堂吃饭。"
        val meal = "我刚拿到饭。袖口的纸鹤扣只告诉你。"
        val natural = "谢谢你惦记，等会儿再聊。"
        val peerAnswer = "她刚说要去吃饭，具体进度可以问她。"
        val replies = buildList {
            add(listOf(declaration))
            if (privateMeal) add(listOf(meal))
            add(listOf("我还没", "出门。"))
            add(listOf("我刚准备", "去吃饭。"))
            add(listOf(natural))
            add(listOf(peerAnswer))
        }
        return withScene(replies, clock = clock) {
            val observations = mutableListOf<PublicTurn>()
            suspend fun record() {
                val call = wire.calls.last()
                assertFalse("铜铃七" in call.text || "纸鹤扣" in call.text || meal in call.text)
                observations += PublicTurn(call.url, call.method, call.jsonWithoutClock(), group.ui.value.error,
                    groupVisible.distinct(), rows().map { it.senderId to it.text })
            }
            val opening = "@青柚 接下来有什么安排？"
            val back = "@青柚 现在怎么样？"
            val publicHistory = listOf(null to opening, sunny.id to declaration, null to back)
            groupSend(opening)
            assertGroupSuccess()
            assertEquals(publicHistory.take(2), rows().map { it.senderId to it.text })
            assertEquals(1, wire.calls.size)
            record()
            openPrivate()
            if (privateMeal) {
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                assertEquals(listOf(MessageRole.USER to question, MessageRole.ASSISTANT to meal),
                    privateRows().map { it.role to it.content })
            } else assertTrue(privateRows().isEmpty())
            // Keep both public histories the same age; a private confirmation (just now) must
            // not replace the 20-second-old public anchor, even in the clock fields compared below.
            db.openHelper.writableDatabase.execSQL(
                "UPDATE group_lines SET createdAt = ? + seq * 1000 WHERE roomId = ?",
                arrayOf(clock.millis() - 22_000L, id)
            )
            reopenGroup()

            // No public departure, queue, photo, or arrival in either arm. Same target and input
            // even on the explicit continuations; neither rejection can become the next prompt.
            for (attempt in 0..2) {
                groupVisible.clear()
                val callsBefore = wire.calls.size
                if (attempt == 0) groupSend(back) else groupContinue()
                assertEquals("one request per tap", callsBefore + 1, wire.calls.size)
                val call = wire.calls.last()
                assertPersona(call, sunny, quiet)
                val planSeconds = PLAN_AGE.find(call.system)?.groupValues?.get(1)?.toInt() ?: -1
                assertTrue("the public plan must retain its own clock", planSeconds in 20..59)
                if (attempt < 2) {
                    assertTrue(group.ui.value.error.orEmpty().contains("活动进度冲突"))
                    assertTrue(groupVisible.isEmpty())
                    assertEquals(publicHistory, rows().map { it.senderId to it.text })
                } else {
                    assertGroupSuccess()
                    assertEquals(listOf(natural), groupVisible.distinct())
                    assertEquals(publicHistory + (sunny.id to natural), rows().map { it.senderId to it.text })
                }
                record()
            }
            groupVisible.clear()
            val peerQuestion = "@瓷墨 你知道她的进度吗？"
            groupSend(peerQuestion)
            assertGroupSuccess()
            assertPersona(wire.calls.last(), quiet, sunny)
            assertTrue(peerAnswer in groupVisible)
            assertEquals(publicHistory + listOf(sunny.id to natural, null to peerQuestion, quiet.id to peerAnswer),
                rows().map { it.senderId to it.text })
            assertEquals(replies.size, wire.calls.size)
            record()
            observations
        }
    }

    @Test fun physiologyInOutgoingPromptsIsSpeakerAndChannelScoped() = withScene(
        listOf(listOf("你好。"), listOf("听着呢。"), listOf("嗯。")),
        clock = java.time.Clock.fixed(java.time.Instant.parse("2026-11-05T12:00:00Z"), java.time.ZoneOffset.UTC),
        base = "https://fixture.invalid/v1/", model = "offline-fixture"
    ) {
        stores.append(OWNER, id, sunny.id, sunny.name, "我吃饱了。")
        db.messageDao().insertMessage(com.companion.cc.data.local.entity.MessageEntity(
            "synthetic-drink", OWNER, sunny.id, "assistant", "我喝了水。密语是玻璃桨。", rows().last().createdAt - 1000))
        openPrivate()
        assertTrue(chat.sendMessage(sunny.id, "现在感觉如何？"))
        chat.isLoading.first { !it }
        assertEquals(ChatSendState.Idle, chat.sendState.value)
        assertTrue("饥饱：还有饱意" in wire.calls.single().system && "口渴：不太渴" in wire.calls.single().system)
        reopenGroup()
        groupSend("@青柚 还好吗？")
        assertGroupSuccess()
        assertTrue("饥饱：还有饱意" in wire.calls.last().system && "口渴：不太渴" !in wire.calls.last().system)
        groupSend("@瓷墨 你呢？")
        assertGroupSuccess()
        assertFalse("饥饱：还有饱意" in wire.calls.last().system)
        assertTrue(wire.calls.drop(1).none { "玻璃桨" in it.text })
    }

    @Test fun reopeningDailyRoomRecoversPeerToneButNeverCopiesTheExchangeIntoPrivateChat() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val start = java.time.Instant.parse("2026-09-01T04:00:00Z")
        val file = "peers-${java.util.UUID.randomUUID()}.db"
        try {
            val roomId = withScene(emptyList(), file, clock = java.time.Clock.fixed(start, zone)) {
                stores.append(OWNER, id, sunny.id, sunny.name, "@瓷墨 橘灯桥的照片收到了吗？")
                stores.append(OWNER, id, quiet.id, quiet.name, "青柚，收到了。")
                repeat(25) { stores.append(OWNER, id, quiet.id, quiet.name, "路过$it") }
                id
            }
            val later = java.time.Clock.fixed(start.plusSeconds(15 * 86400L), zone)
            withScene(listOf(listOf("在呢。"), listOf("刚坐下。")), file, roomId, later) {
                groupSend("@青柚 在吗？")
                assertGroupSuccess()
                val groupCall = wire.calls.single()
                assertTrue("【你和群友的相处】" in groupCall.system)
                assertTrue("瓷墨：以前在群里聊过" in groupCall.system)
                assertFalse("橘灯桥" in groupCall.text)
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, "你在做什么？"))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                assertEquals(2, wire.calls.size)
                assertFalse(listOf("你和群友的相处", "橘灯桥", quiet.name, ROOM).any { it in wire.calls.last().text })
            }
        } finally {
            RuntimeEnvironment.getApplication().deleteDatabase(file)
        }
    }

    @Test fun threeDaysAfterReopeningSharedTopicReturnsButThePlanAndPrivateDetailsDoNot() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val start = java.time.Instant.parse("2026-09-01T04:00:00Z")
        val file = "life-${java.util.UUID.randomUUID()}.db"
        fun project(system: String): String {
            assertTrue("这一生活日的小事：" in system)
            return system.substringAfter("这一生活日的小事：").substringBefore("计划还没完成")
        }
        try {
            val (roomId, firstDay) = withScene(listOf(listOf(plan)), file, clock = java.time.Clock.fixed(start, zone)) {
                groupSend("@青柚 有什么安排？")
                assertGroupSuccess()
                val first = project(wire.calls.single().system)
                repeat(25) { stores.append(OWNER, id, quiet.id, quiet.name, "路过打个招呼$it") }
                id to first
            }
            val later = java.time.Clock.fixed(start.plusSeconds(3 * 86400L), zone)
            withScene(listOf(listOf("当时写的是苔邮筒。"), listOf("今天有件有意思的小事。")), file, roomId, later) {
                groupSend("@青柚 群内便签写的是什么？")
                assertGroupSuccess()
                val groupCall = wire.calls.single()
                assertTrue("[相关旧话]" in groupCall.text && plan in groupCall.text && "仅历史发言" in groupCall.text)
                assertFalse("苔邮筒" in groupCall.system || "【你的实际进度】" in groupCall.system)
                val today = project(groupCall.system)
                assertTrue(firstDay != today)
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, "今天有什么新鲜事？"))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                assertEquals(2, wire.calls.size)
                val privateCall = wire.calls.last()
                assertEquals(today, project(privateCall.system))
                assertFalse(listOf("苔邮筒", "群内便签", "【你的实际进度】", quiet.name, ROOM).any { it in privateCall.text })
            }
        } finally {
            RuntimeEnvironment.getApplication().deleteDatabase(file)
        }
    }

    @Test fun diskReopenAcrossMidnightPreservesPublicOutingAndPrivateBoundary() {
        val zone = java.time.ZoneId.systemDefault()
        val start = java.time.LocalDateTime.of(2026, 9, 5, 23, 59, 40).atZone(zone).toInstant()
        val file = "midnight-${java.util.UUID.randomUUID()}.db"
        val context = RuntimeEnvironment.getApplication()
        try {
            val id = withScene(listOf(listOf(plan), listOf(photo), listOf("我正在看书。")), file,
                clock = java.time.Clock.fixed(start, zone)) {
                groupSend("@青柚 接下来呢？")
                groupSend("@青柚 路上看到什么？")
                groupSend("@瓷墨 在做什么？")
                assertGroupSuccess()
                assertEquals(listOf(plan, photo, "我正在看书。"), rows().filter { it.senderId != null }.map { it.text })
                assertTrue(rows().all { it.createdAt == start.toEpochMilli() })
                assertTrue("23:59:40" in wire.calls.last().system)
                id
            }
            assertTrue(context.getDatabasePath(file).isFile)
            val next = java.time.Clock.fixed(start.plusSeconds(40), zone)
            withScene(listOf(listOf(privateAnswer), listOf("我还没出门。"), listOf(progress), listOf("这一页还挺有意思的。")), file, id, next) {
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                assertEquals(privateAnswer, privateRows().last().content)
                val privateCall = wire.calls.single()
                assertPersona(privateCall, sunny, quiet)
                assertDeparture(privateCall.system)
                assertTrue("40 秒前开始" in privateCall.system && "已经在途中" in privateCall.system && "00:00:20" in privateCall.system)
                assertFalse(listOf(ROOM, quiet.name, "苔邮筒", "银杏").any { it in privateCall.text })
                reopenGroup()
                groupSend("@青柚 还好吗？")
                assertTrue(group.ui.value.error.orEmpty().contains("活动进度冲突"))
                assertTrue(groupVisible.isEmpty())
                groupContinue()
                assertGroupSuccess()
                for (call in wire.calls.subList(1, 3)) {
                    assertPersona(call, sunny, quiet)
                    assertTrue("40 秒前开始" in call.system && "已经在途中" in call.system && "00:00:20" in call.system)
                }
                groupSend("@瓷墨 你呢？")
                assertGroupSuccess()
                val peer = wire.calls.last()
                assertPersona(peer, quiet, sunny)
                assertTrue("看书" in peer.system && "已经在途中" !in peer.system)
                assertEquals(4, wire.calls.size)
                assertTrue(wire.calls.drop(1).none { question in it.text || "铜铃七" in it.text || "纸鹤扣" in it.text })
                assertEquals(listOf(sunny.id to plan, sunny.id to photo, quiet.id to "我正在看书。", sunny.id to progress,
                    quiet.id to "这一页还挺有意思的。"), rows().filter { it.senderId != null }.map { it.senderId to it.text })
            }
        } finally {
            context.deleteDatabase(file)
        }
    }

    @Test fun busyRoomKeepsEvictedPublicProgressWithoutExpandingTheTranscript() {
        val now = java.time.Clock.fixed(java.time.Instant.parse("2026-09-05T04:00:40Z"), java.time.ZoneId.systemDefault())
        withScene(listOf(listOf(plan), listOf(photo), listOf(privateAnswer), listOf("我还没出门。"),
            listOf(progress), listOf("这一页还挺有意思的。")), clock = now) {
            groupSend("@青柚 午饭的安排呢？")
            groupSend("@青柚 看到什么了？")
            val own = rows().filter { it.senderId == sunny.id }
            assertEquals(listOf(plan, photo), own.map { it.text })
            own.forEachIndexed { i, row ->
                db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                    arrayOf(now.millis() - 40_000 + i * 15_000, row.id))
            }
            repeat(com.companion.cc.domain.group.GroupRules.CONTEXT_RECENT_LIMIT + 8) { i ->
                stores.append(OWNER, id, quiet.id, quiet.name, "我正在看书。第${i}页有个注解。")
            }
            val publicRows = stores.context(OWNER, id, sunny.id).lines
            assertEquals(com.companion.cc.domain.group.GroupRules.CONTEXT_RECENT_LIMIT, publicRows.size)
            assertTrue(publicRows.all { it.senderId == quiet.id })
            openPrivate()
            assertTrue(chat.sendMessage(sunny.id, question))
            chat.isLoading.first { !it }
            assertEquals(ChatSendState.Idle, chat.sendState.value)
            val privateCall = wire.calls.last()
            assertPersona(privateCall, sunny, quiet)
            assertTrue("40 秒前开始" in privateCall.system && "已经在途中" in privateCall.system)
            assertFalse(listOf("苔邮筒", quiet.name, ROOM, "银杏", "页有个注解").any { it in privateCall.text })
            // A more recent declaration by this same member in another room must not enter this room.
            val other = stores.create(OWNER, "第二个群", listOf(sunny.id, quiet.id), GroupMode.CHAT)
            stores.append(OWNER, other, sunny.id, sunny.name, "我正在跑步。另一个群的标记是茶罐。")
            reopenGroup()
            groupVisible.clear()
            groupSend("@青柚 现在怎么样？")
            assertTrue(group.ui.value.error.orEmpty().contains("活动进度冲突"))
            assertTrue(groupVisible.isEmpty())
            assertTrue(rows().none { it.text == "我还没出门。" })
            groupContinue()
            assertGroupSuccess()
            for (call in wire.calls.takeLast(2)) {
                assertPersona(call, sunny, quiet)
                assertTrue("40 秒前开始" in call.system && "（25 秒）" in call.system && "已经在途中" in call.system)
                assertTrue("准备吃饭" in call.system && "同行者" in call.system)
                assertFalse(listOf("茶罐", "铜铃七", "纸鹤扣", "苔邮筒", "银杏", "第0页").any { it in call.text })
            }
            groupSend("@瓷墨 你呢？")
            assertGroupSuccess()
            val peer = wire.calls.last()
            assertPersona(peer, quiet, sunny)
            assertTrue("正在看书" in peer.system && "已经在途中" !in peer.system)
            assertEquals(6, wire.calls.size)
        }
    }

    @Test fun removedClearedAndExpiredEvidenceCannotReappearInPublicRequests() {
        val now = java.time.Clock.fixed(java.time.Instant.parse("2026-09-05T04:00:40Z"), java.time.ZoneId.systemDefault())
        for (cut in listOf("photo", "plan", "clear", "expiry", "rejoin")) {
            withScene(listOf(listOf("嗯，听着呢。")), clock = now) {
                val a = stores.append(OWNER, id, sunny.id, sunny.name, plan)
                val b = stores.append(OWNER, id, sunny.id, sunny.name, photo)
                val sql = db.openHelper.writableDatabase
                val window = com.companion.cc.domain.character.RecentActivity.WINDOW_MS
                val cutoff = now.millis() - window
                // Exercise the exact expiry edge. The same two rows are still visible 1 ms before it.
                if (cut == "expiry") sql.execSQL("UPDATE group_lines SET createdAt=? WHERE roomId=?", arrayOf(cutoff + 1, id))
                assertTrue("已经在途中" in requireNotNull(stores.context(OWNER, id, sunny.id).activity).guidance(now.millis()))
                when (cut) {
                    // The group UI has no single-line recall command. Model its persisted outcome
                    // by removing exactly that source row; do not substitute unmarking a bookmark.
                    "photo", "plan" -> sql.execSQL("DELETE FROM group_lines WHERE userId=? AND roomId=? AND id=?",
                        arrayOf(OWNER, id, if (cut == "photo") b.id else a.id))
                    "clear" -> db.groupDao().deleteLines(OWNER, id)
                    "expiry" -> sql.execSQL("UPDATE group_lines SET createdAt=? WHERE roomId=?", arrayOf(cutoff, id))
                    "rejoin" -> {
                        stores.update(OWNER, id, ROOM, listOf(quiet.id, "third-synthetic"), GroupMode.CHAT)
                        stores.update(OWNER, id, ROOM, listOf(quiet.id, sunny.id), GroupMode.CHAT)
                    }
                }
                repeat(com.companion.cc.domain.group.GroupRules.CONTEXT_RECENT_LIMIT + 1) {
                    stores.append(OWNER, id, quiet.id, quiet.name, "我正在看书。")
                }
                reopenGroup()
                groupSend("@青柚 想聊聊吗？")
                assertGroupSuccess()
                val call = wire.calls.single()
                assertFalse(cut, "已经在途中" in call.system || "苔邮筒" in call.text || "银杏" in call.text)
                when (cut) {
                    "photo" -> assertTrue("准备吃饭" in call.system && "已经拍过照片" !in call.system)
                    "plan" -> assertTrue("拍过照片" in call.system && "正在拍照" !in call.system && "准备吃饭" !in call.system)
                    else -> assertFalse(cut, "【你的实际进度】" in call.system)
                }
            }
        }
    }

    @Test fun slidingWindowSeparatesRecentConfirmationFromExpiredPlansAndIncidentalPhotos() {
        val baseline = java.time.Instant.parse("2026-09-05T04:00:00Z")
        for ((seconds, confirmation) in listOf(1800L to true, 1860L to true, 1800L to false, 1860L to false,
            1815L to false, 3480L to true)) {
            val now = java.time.Clock.fixed(baseline.plusSeconds(seconds), java.time.ZoneId.systemDefault())
            withScene(listOf(listOf("谢谢你惦记。纸鹤扣只告诉你。"), listOf("等会儿再聊。")), clock = now) {
                suspend fun declare(content: String, offset: Long) {
                    val line = stores.append(OWNER, id, sunny.id, sunny.name, content)
                    db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                        arrayOf(baseline.plusSeconds(offset).toEpochMilli(), line.id))
                }
                declare(plan, 0)
                declare(photo, 15)
                if (confirmation) declare("我还在排队。", 28 * 60)
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                reopenGroup()
                groupSend("@青柚 现在怎么样？")
                assertGroupSuccess()
                assertEquals(2, wire.calls.size)
                for (call in wire.calls) {
                    assertPersona(call, sunny, quiet)
                    val system = call.system
                    assertFalse("$seconds $confirmation", listOf("准备吃饭", "正在吃饭", "正在拍照", "这段安排有同行者").any { it in system })
                    if (confirmation && seconds < 3480) {
                        assertTrue("${seconds - 1680} 秒前最后确认正在排队。" in system)
                        assertFalse("排队等餐" in system || "秒前开始这段安排" in system)
                    } else {
                        assertFalse("【你的实际进度】" in system)
                        assertEquals(!confirmation && seconds < 1815, "【近期提到的事】" in system)
                    }
                }
                val (privateCall, publicCall) = wire.calls
                assertTrue(listOf(ROOM, quiet.name, "苔邮筒", "银杏").none { it in privateCall.text })
                assertTrue("仅历史发言]" in publicCall.text && "苔邮筒" in publicCall.text)
                assertFalse("纸鹤扣" in publicCall.text || "铜铃七" in publicCall.text)
            }
        }
    }

    @Test fun queuePurposeIsNotInferredFromThePreviousMealOrItsCompanion() {
        for ((declaration, detail) in listOf(
            "我正在排队取快递。" to "办理另一件事", "我在排队买电影票。" to "办理另一件事",
            "我在食堂排队取快递。" to "办理另一件事", "我在排队呢。" to "未说明排队目的",
            "我在排队好久了。" to "未说明排队目的", "我在排队等餐。" to "正在排队等餐",
            "我正在排队取午饭。" to "正在排队等餐")) {
            withScene(listOf(listOf(plan), listOf(declaration), listOf("嗯，我看到消息了。"), listOf("等会儿聊。"))) {
                groupSend("@青柚 有安排吗？")
                groupSend("@青柚 现在怎么样？")
                assertGroupSuccess()
                assertEquals(declaration, rows().last().text)
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                reopenGroup()
                groupSend("@青柚 还好吗？")
                assertGroupSuccess()
                assertEquals(4, wire.calls.size)
                for (call in wire.calls.takeLast(2)) {
                    assertTrue(declaration, detail in call.system)
                    if (detail != "正在排队等餐") {
                        assertFalse("正在排队等餐" in call.system)
                        assertTrue("先前提过用餐安排" in call.system)
                    }
                    if (detail == "办理另一件事") assertFalse("同行者" in call.system)
                }
                assertFalse(listOf("快递", "电影票", "苔邮筒", quiet.name).any { it in wire.calls[2].text })
                assertFalse("铜铃七" in wire.calls[3].text)
            }
        }
    }

    @Test fun companionCorrectionAndSoloQueueKeepDifferentScopesAcrossReopen() {
        val start = java.time.Instant.parse("2026-09-05T04:00:00Z")
        fun clock(seconds: Long) = java.time.Clock.fixed(start.plusSeconds(seconds), java.time.ZoneId.systemDefault())
        val outing = "我和小麦准备去吃饭。"
        val mismatches = mutableListOf<String>()
        for ((update, alone) in listOf("我说错了，小麦没来，我一个人去吃饭。" to true,
            "我一个人排队，小麦在旁边等我。" to false)) {
            val file = "companion-${java.util.UUID.randomUUID()}.db"
            val ack = listOf("看到了，等会儿聊。")
            suspend fun Scene.checkReturn(age: Long) {
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                val privateCall = wire.calls.last()
                assertFalse("小麦" in privateCall.text || ROOM in privateCall.text)
                reopenGroup()
                groupSend("@青柚 现在怎么样？")
                assertGroupSuccess()
                val publicCall = wire.calls.last()
                assertTrue(outing in publicCall.text && update in publicCall.text)
                assertFalse("铜铃七" in publicCall.text)
                for ((scope, call) in listOf("私聊" to privateCall, "回群" to publicCall)) {
                    val hint = call.system.substringAfter("【你的实际进度】").substringBefore('\n')
                    if ("$age 秒前开始这段安排" !in hint || "吃饭" !in hint && "用餐" !in hint ||
                        (if (alone) "明确独行" !in hint || "承接同一位同行者" in hint || "${age - 15} 秒前" !in hint
                         else "独自排队" !in hint || "同行者" !in hint || "${age - 15} 秒前最后确认" !in hint))
                        mismatches += "$scope T+$age $update -> $hint"
                }
            }
            try {
                val room = withScene(listOf(listOf(outing), listOf(update), ack, ack), file, clock = clock(40)) {
                    groupSend("@青柚 今天有什么安排？")
                    groupSend("@青柚 有什么要补充的？")
                    assertGroupSuccess()
                    val own = rows().filter { it.senderId == sunny.id }
                    assertEquals(listOf(outing, update), own.map { it.text })
                    own.forEachIndexed { i, line ->
                        db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                            arrayOf(start.plusSeconds(i * 15L).toEpochMilli(), line.id))
                    }
                    checkReturn(40)
                    id
                }
                withScene(listOf(ack, ack), file, room, clock(55)) { checkReturn(55) }
            } finally {
                RuntimeEnvironment.getApplication().deleteDatabase(file)
            }
        }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }

    private enum class Boundary { NONE, OTHER_ROOM, CLEAR, REJOIN }
    private data class Turn(val age: Long, val text: String, val privateChat: Boolean = false)
    private data class MealCase(
        val turns: List<Turn>, val expected: String, val reject: Boolean = false,
        val boundary: Boundary = Boundary.NONE
    )

    @Test fun privateMealBetweenPublicDepartureAndSnapshot() {
        val leave = Turn(1200, "我刚出发去食堂吃饭。")
        val wait = Turn(40, "我还在食堂排队等餐。", true)
        val ate = Turn(20, "我吃完了。", true)
        val snap = Turn(10, "我顺手拍了一张路边的银杏。")
        val reading = Turn(15, "我正在看书。")
        val meal = listOf(leave, wait, ate)
        val finished = "已结束吃饭"
        val standalone = "10 秒前拍过照片"
        for (case in listOf(
            MealCase(meal, finished, true), MealCase(meal + snap, finished, true),
            MealCase(meal + snap.copy(age = 15) + snap, finished, true),
            MealCase(listOf(leave, wait, snap.copy(age = 30), ate, snap), finished, true),
            MealCase(meal + snap.copy(age = 20) + snap, "最后确认正在排队等餐", true),
            MealCase(listOf(leave, wait.copy(age = 400), ate.copy(age = 300), snap), finished),
            MealCase(meal + reading + snap, "正在看书"),
            MealCase(meal + Turn(15, "我正在吃饭。") + snap, "正在吃饭"),
            MealCase(listOf(leave, wait.copy(age = 300), ate.copy(age = 260),
                Turn(200, "我刚出发去图书馆自习。"), snap), "200 秒前开始这段安排"),
            // Changing activity in private drops the first roadside photo. Only the indoor one follows it.
            MealCase(meal + snap.copy(age = 18) + reading.copy(privateChat = true) +
                Turn(10, "我在窗边拍了一张照片。"), "已经拍过照片，但不能凭这一点推断已出门"),
            MealCase(listOf(leave, reading.copy(age = 60), wait, ate, snap), "在路上，目的为吃饭",
                boundary = Boundary.OTHER_ROOM),
            MealCase(meal + snap, standalone, boundary = Boundary.CLEAR),
            MealCase(meal + snap, standalone, boundary = Boundary.REJOIN),
            MealCase(listOf(leave.copy(age = 1800), wait, ate, snap), standalone),
            MealCase(meal + Turn(15, "我正在排队取快递。") + snap, "办理另一件事")
        )) {
            val control = runMealArm(case, false)
            val withMeal = runMealArm(case, true)
            assertEquals("$case: raw group requests, streams, decisions and history", control, withMeal)
        }
    }

    private fun runMealArm(case: MealCase, withPrivate: Boolean): List<PublicTurn> {
        val now = java.time.Instant.parse("2026-09-05T04:00:00Z")
        val turns = case.turns.filter { withPrivate || !it.privateChat }
        val clock = object : java.time.Clock() {
            @Volatile var time = now.minusSeconds(turns.first().age)
            override fun instant() = time
            override fun getZone() = java.time.ZoneId.systemDefault()
            override fun withZone(zone: java.time.ZoneId) = fixed(time, zone)
        }
        val home = "我已经回宿舍修图了。"
        val secret = "纸鹤扣。"
        val chunks = listOf("我已", home.drop(2))
        val replies = turns.map { listOf(it.text) } + listOf(chunks + secret, chunks)
        return withScene(replies, clock = clock) {
            val public = mutableListOf<PublicTurn>()
            suspend fun sendPublic(expected: String, room: String = id) {
                groupVisible.clear()
                groupSend("@青柚 到哪了？")
                assertGroupSuccess()
                val call = wire.calls.last()
                assertFalse(listOf("铜铃七", secret, "排队等餐", "我吃完了", "已结束吃饭", "还在等餐").any { it in call.text })
                val history = stores.lines(OWNER, room, 30).first()
                assertEquals(expected, history.last().text)
                assertEquals(sunny.id, history.last().senderId)
                assertEquals(clock.millis(), history.last().createdAt)
                assertTrue(expected in groupVisible)
                public += PublicTurn(call.url, call.method, call.json, group.ui.value.error,
                    groupVisible.distinct(), history.map { it.senderId to it.text })
            }
            suspend fun sendPrivate() {
                openPrivate()
                privateVisible.clear()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
            }
            for (turn in turns) {
                clock.time = now.minusSeconds(turn.age)
                if (turn.privateChat) {
                    // The assistant is saved at least one millisecond after its question.
                    clock.time = clock.time.minusMillis(1)
                    sendPrivate()
                    assertEquals(ChatSendState.Idle, chat.sendState.value)
                    val row = privateRows().last()
                    assertEquals(turn.text, row.content)
                    assertEquals(MessageRole.ASSISTANT, row.role)
                    assertEquals(now.minusSeconds(turn.age).toEpochMilli(), row.timestamp)
                } else {
                    if (turn == turns.last()) when (case.boundary) {
                        Boundary.CLEAR -> db.groupDao().deleteLines(OWNER, id)
                        Boundary.REJOIN -> {
                            stores.update(OWNER, id, ROOM, listOf(quiet.id, "third-synthetic"), GroupMode.CHAT)
                            stores.update(OWNER, id, ROOM, listOf(quiet.id, sunny.id), GroupMode.CHAT)
                        }
                        else -> Unit
                    }
                    if (case.boundary == Boundary.OTHER_ROOM && turn == turns[1]) {
                        val other = stores.create(OWNER, "第二个群", listOf(sunny.id, quiet.id), GroupMode.CHAT)
                        group.ui.first { it.rooms.any { room -> room.id == other } }
                        group.select(other)
                        group.ui.first { it.room?.id == other }
                        sendPublic(turn.text, other)
                    } else {
                        reopenGroup()
                        sendPublic(turn.text)
                    }
                }
            }
            clock.time = now
            val before = privateRows().size
            sendPrivate()
            val priv = wire.calls.last()
            assertFalse("银杏" in priv.text || turns.first().text in priv.text || ROOM in priv.text)
            assertTrue(turns.filter { it.privateChat }.all { it.text in priv.text })
            if (withPrivate) assertPrivateProgress(case, priv)
            val saved = privateRows().drop(before).map { it.content }
            if (withPrivate && case.reject) {
                assertTrue(chat.sendState.value is ChatSendState.RetryableFailure)
                assertTrue(chat.error.value?.userMessage.orEmpty().contains("活动进度冲突"))
                assertTrue(privateVisible.isEmpty())
                assertEquals(listOf(question), saved)
            } else {
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                assertTrue(home + secret in privateVisible)
                assertEquals(listOf(question, home + secret), saved)
            }
            reopenGroup()
            sendPublic(home)
            assertEquals(replies.size, wire.calls.size)
            public
        }
    }

    private fun assertPrivateProgress(case: MealCase, call: Sent) {
        val hint = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
        if (case.expected == "10 秒前拍过照片") {
            assertTrue(hint.isEmpty() && case.expected in call.system)
            return
        }
        assertTrue("$case: $hint", case.expected in hint)
        if (case.expected == "已结束吃饭") {
            val (wait, ate) = case.turns.filter { it.privateChat }
            assertTrue(hint, "1200 秒前开始这段安排" in hint && "${wait.age} 秒前还在等餐" in hint &&
                "${ate.age} 秒前更新了用餐进度" in hint && "正在吃饭" !in hint)
            assertEquals(case.turns.any { "银杏" in it.text }, "拍过照片" in hint)
        } else {
            assertFalse("还在等餐" in hint || "已结束吃饭" in hint)
        }
    }

    @Test fun splittingDinnerAndTheReturnAcrossPublicTurnsCannotSkipTheWait() {
        val leave = "我刚出发去食堂吃饭。"
        val waiting = "我还在食堂排队等餐。"
        val pickup = "我刚拿到饭。"
        val finished = "我吃完了。"
        val home = "我已经回宿舍修图了。"
        val returned = "我已经回到宿舍了。"
        val editing = "我正在修图。"
        val all = "吃完了，已经回宿舍修图了。"
        val future = "等吃完饭再回宿舍修图。"
        val errand = "我正在排队取快递。"
        val cancel = "计划有变，不吃饭了。"
        val now = java.time.Instant.parse("2026-09-05T04:20:00Z")
        data class Case(val steps: List<Pair<Long, String>>, val reply: String, val reject: Boolean)
        val queue = listOf(40L to waiting)
        val got = queue + (30L to pickup)
        val ate = queue + (20L to finished)
        val snapshot = "我顺手拍了一张路边的银杏。"
        val afterPhoto = ate + (10L to snapshot)
        val expired = listOf(1840L to waiting, 1820L to finished, 10L to snapshot)
        val errors = mutableListOf<String>()
        for (c in listOf(
            Case(queue, pickup + all, true), Case(queue, finished + home, true), Case(queue, pickup, false),
            Case(got, all, true), Case(ate, home, true), Case(got + (20L to finished), home, true),
            // Stop at the first impossible step. With enough time the same steps can all be saved separately.
            Case(got + (20L to finished), returned, true),
            Case(listOf(480L to waiting, 450L to pickup, 240L to finished, 60L to returned), editing, false),
            Case(ate, editing, false), Case(got, editing, false),
            Case(got, "好呀。[动作: 吃完了，已经回宿舍修图了]", true),
            Case(ate, "在呢。[场景: 房间=宿舍; 活动=正在修图]", true),
            Case(got, future, false), Case(ate, "我打算晚点回宿舍修图。", false),
            Case(listOf(400L to waiting, 300L to pickup), all, false),
            Case(listOf(400L to waiting, 300L to finished), home, false),
            Case(listOf(40L to errand), home, false), Case(queue + (20L to cancel), home, false),
            Case(ate + (10L to errand), "我刚取到快递。", false),
            Case(ate + (10L to errand), home, false), Case(got + (10L to photo), all, true),
            Case(listOf(130L to waiting, 20L to finished), home, true),
            Case(listOf(180L to waiting, 170L to finished), home, false),
            Case(ate, returned, true), Case(afterPhoto, returned, true), Case(afterPhoto, home, true),
            Case(afterPhoto, "好呀。[动作: 已经回到宿舍了]", true),
            Case(afterPhoto, "在呢。[场景: 房间=宿舍; 活动=正在修图]", true),
            Case(afterPhoto, editing, false), Case(afterPhoto + (5L to errand), home, false),
            Case(listOf(400L to waiting, 300L to finished, 10L to snapshot), home, false),
            Case(expired, home, false)
        )) {
            val departureAge = if (c.steps == expired) 2400L else 1200L
            val clock = object : java.time.Clock() {
                @Volatile var time = now.minusSeconds(departureAge)
                override fun instant() = time
                override fun getZone() = java.time.ZoneId.systemDefault()
                override fun withZone(zone: java.time.ZoneId) = fixed(time, zone)
            }
            val history = listOf(departureAge to leave) + c.steps
            val chunks = listOf(c.reply.take(2), c.reply.drop(2))
            val secret = "纸鹤扣。"
            withScene(history.map { listOf(it.second) } + listOf(chunks + secret, chunks), clock = clock) {
                for ((age, text) in history) {
                    clock.time = now.minusSeconds(age)
                    groupSend("@青柚 到哪里了？")
                    assertGroupSuccess()
                    val saved = rows().last()
                    assertEquals(text, saved.text)
                    assertEquals(sunny.id, saved.senderId)
                    assertEquals(clock.millis(), saved.createdAt)
                }
                val opening = rows().map { it.text }
                groupVisible.clear()
                clock.time = now
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                val privateRejected = chat.sendState.value is ChatSendState.RetryableFailure &&
                    chat.error.value?.userMessage.orEmpty().contains("活动进度冲突")
                reopenGroup()
                val back = "@青柚 现在呢？"
                groupSend(back)
                val publicRejected = group.ui.value.error?.contains("活动进度冲突") == true
                assertEquals(history.size + 2, wire.calls.size)
                val (priv, pub) = wire.calls.takeLast(2)
                assertTrue(history.all { it.second in pub.text && it.second !in priv.text })
                assertFalse("铜铃七" in pub.text || secret in pub.text)
                fun hint(call: Sent) = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
                val progress = hint(priv)
                assertEquals(progress, hint(pub))
                val (age, step) = c.steps.last { it.second != photo && it.second != snapshot }
                if (c.steps == expired) {
                    assertTrue(progress.isEmpty())
                    assertTrue(listOf(priv, pub).all { "10 秒前拍过照片" in it.system })
                } else if (step == pickup || step == finished) {
                    if ("1200 秒前开始这段安排" !in progress || "${c.steps.first().first} 秒前还在等餐" !in progress ||
                        "$age 秒前更新了用餐进度" !in progress || (step == finished) != ("已结束吃饭" in progress) ||
                        "最后确认正在排队" in progress || step == finished && "正在吃饭" in progress ||
                        c.steps.last().second == snapshot && ("拍过照片" !in progress || "原安排并未因此结束" in progress))
                        errors += "$c progress=$progress"
                } else if (step == errand || step == cancel) assertFalse("还在等餐" in progress)
                val saved = privateRows().map { it.content }
                val room = rows().map { it.text }
                val disposition = if (c.reject) {
                    privateVisible.isEmpty() && groupVisible.isEmpty() && saved == listOf(question) && room == opening + back
                } else {
                    c.reply + secret in privateVisible && c.reply in groupVisible &&
                        saved == listOf(question, c.reply + secret) && room == opening + back + c.reply
                }
                if (privateRejected != c.reject || publicRejected != c.reject || !disposition)
                    errors += "$c rejected=$privateRejected/$publicRejected visible=$privateVisible/$groupVisible saved=$saved/${room.last()} hint=$progress"
                if (privateRejected) verify(settings, never()).saveInnerState(any(), any())
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun aLateDepartureUsesTheSameTripClockAsAnImmediateOneInBothChats() {
        val now = java.time.Clock.fixed(java.time.Instant.parse("2026-09-05T04:20:00Z"), java.time.ZoneId.systemDefault())
        val leave = "我刚出发去食堂吃饭。"
        val wait = "我还在排队等餐。"
        val onSite = "我还在食堂排队等餐。"
        val other = "我正在排队取快递。"
        val returned = "吃完了，已经回宿舍修图了。"
        data class Route(val first: String?, val last: String, val age: Long, val rejectReturn: Boolean)
        val errors = mutableListOf<String>()
        for (route in listOf(Route(null, leave, 40, true), Route(plan, leave, 40, true), Route(plan, leave, 90, true),
            Route(leave, wait, 40, true), Route(null, wait, 40, true), Route(leave, wait, 90, true), Route(leave, wait, 300, false),
            Route(leave, onSite, 40, true), Route(null, onSite, 40, true),
            Route(leave, other, 40, false), Route(leave, photo, 40, false))) {
            val mealQueue = route.last == wait || route.last == onSite
            val history = listOfNotNull(route.first, route.last)
            val probes = buildList {
                add(returned to route.rejectReturn)
                add("好呀。[动作: 吃完了，已经回宿舍修图了]" to route.rejectReturn)
                add("吃完了。[场景: 房间=宿舍; 活动=正在修图]" to route.rejectReturn)
                if (route.last == onSite) {
                    add("这次到食堂后我已经在这里排队等餐两个小时了。" to (route.first == leave))
                    add("这次到食堂后我已经在这里排队等餐10分钟了。" to false)
                    add("这次到食堂后，我已经在这里排队等餐三十分钟了。" to (route.first == leave))
                    add("上次到食堂后我已经在这里排队等餐两个小时了。" to false)
                    add("我在线上已经等号两个小时了。" to false)
                    add("我已经等了两个小时了。" to false)
                }
                if (route.last == wait && route.age == 40L) {
                    if (route.first == leave) add("从这次出发到现在已经走了20分钟了。" to false)
                    add("我刚拿到饭。" to false)
                    add("我已经等了两个小时了。" to false)
                    add("我顺手拍了一张。" to false)
                    add("等吃完饭再回宿舍修图。" to false)
                }
                if (route.last == leave && route.age == 40L) {
                    add("我吃完了。" to true)
                    add("我刚到食堂了。" to false)
                    add(wait to false)
                    add("等吃完饭再回宿舍修图。" to false)
                    add("我说错了，其实还没出门。" to false)
                    add("刚到啦。[场景: 地点=食堂; 活动=正在排队等餐]" to false)
                }
            }
            for ((reply, reject) in probes) {
                val chunks = listOf(reply.take(2), reply.drop(2))
                withScene(history.map { listOf(it) } + listOf(chunks, chunks), clock = now) {
                    for ((index, line) in history.withIndex()) {
                        groupSend("@青柚 现在怎么样？")
                        assertGroupSuccess()
                        val saved = rows().last()
                        assertEquals(line, saved.text)
                        val age = if (index == history.lastIndex) route.age else 1200L
                        db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                            arrayOf(now.millis() - age * 1000L, saved.id))
                    }
                    val before = rows().map { it.text }
                    groupVisible.clear()
                    openPrivate()
                    assertTrue(chat.sendMessage(sunny.id, question))
                    chat.isLoading.first { !it }
                    val privateRejected = chat.sendState.value is ChatSendState.RetryableFailure &&
                        chat.error.value?.userMessage.orEmpty().contains("活动进度冲突")
                    reopenGroup()
                    val back = "@青柚 后来呢？"
                    groupSend(back)
                    val publicRejected = group.ui.value.error?.contains("活动进度冲突") == true
                    assertEquals(history.size + 2, wire.calls.size)
                    val (priv, pub) = wire.calls.takeLast(2)
                    assertTrue((history + listOf(ROOM, quiet.name, "苔邮筒", "银杏")).none { it in priv.text })
                    assertTrue(history.all { it in pub.text })
                    assertFalse("铜铃七" in pub.text)
                    fun hint(call: Sent) = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
                    val progress = hint(priv)
                    val start = when {
                        route.last == other -> "40 秒前最后确认正在排队办理另一件事"
                        route.first != null -> "1200 秒前开始这段安排"
                        route.last == leave -> "40 秒前开始这段安排"
                        else -> "40 秒前最后确认正在排队等餐"
                    }
                    val fresh = route.last == leave && route.age < 60
                    if (progress != hint(pub) || start !in progress ||
                        ("还不到一分钟" in progress) != fresh || "已结束" in progress ||
                        route.first == plan && "${route.age} 秒前明确出发" !in progress ||
                        mealQueue && ("${route.age} 秒前最后确认正在排队等餐" !in progress ||
                            "不代表现在仍在排队或事情已经办完" !in progress || "这次确认之后算起" !in progress) ||
                        route.last == photo && "已经拍过照片" !in progress) errors += "$route hint=$progress"
                    val saved = privateRows()
                    val expected = com.companion.cc.domain.message.MessageContentParser.parse(reply)
                    val assistant = saved.singleOrNull { it.role == MessageRole.ASSISTANT }
                    val disposition = if (reject) {
                        privateVisible.isEmpty() && groupVisible.isEmpty() && saved.map { it.content } == listOf(question) &&
                            rows().map { it.text } == before + back
                    } else {
                        saved.map { it.content } == listOf(question, expected.dialogue) && assistant?.content == expected.dialogue &&
                            assistant.action == expected.action && reply in privateVisible && reply in groupVisible &&
                            rows().map { it.text } == before + back + reply
                    }
                    if (privateRejected != reject || publicRejected != reject || !disposition)
                        errors += "$route $reply rejected private=$privateRejected public=$publicRejected visible=$privateVisible/$groupVisible " +
                            "saved=${assistant?.content}/${assistant?.action} group=${rows().last().text}"
                    if (privateRejected) verify(settings, never()).saveInnerState(any(), any())
                    else if (expected.scene != null) {
                        val state = argumentCaptor<String>()
                        verify(settings, atLeastOnce()).saveInnerState(eq("$OWNER:${sunny.id}"), state.capture())
                        assertTrue(requireNotNull(expected.scene).activity in state.lastValue)
                    }
                }
            }
        }
        assertTrue(errors.distinct().joinToString("\n"), errors.isEmpty())
    }

    @Test fun elapsedMinutesNeedAnActualDepartureNotAPlanOrQueueObservation() {
        val departure = "我刚出发去食堂吃饭。群内便签是苔邮筒。"
        val chinese = "从刚才出发到现在已经过去二十分钟了。"
        val digits = "从出发到现在已经过了20分钟。"
        val queue = "我还在排队等餐。"
        data class Case(val reply: String, val reject: Boolean, val age: Long = 40, val origin: String = departure,
                        val update: String? = null)
        val cases = listOf(
            Case(chinese, true), Case(digits, true), Case(digits, true, origin = "我刚出发了。"),
            Case(chinese, false, 1200), Case(digits, false, 1200, update = queue),
            Case(digits, false, 1190), Case("从出发到现在已经过去一分钟了。", false),
            Case("从出发到现在，已经过去了十五分钟。", true),
            Case("从刚才出发到现在已经过了20分钟吗？", false),
            Case("如果从出发到现在已经过了20分钟，就联系我。", false),
            Case("还要20分钟。", false), Case("20分钟后见。", false),
            Case("今天上午写报告用了两个小时。", false),
            Case("她说：“从出发到现在已经过了20分钟，路上花了两个小时。”", false),
            Case("已经过去了五个小时。", true),
            Case("从这次出发到现在已经走了两个小时了。", true),
            Case("我已经走了两个小时了。", true),
            Case("今天上午我已经走了两个小时了。", false),
            Case("拍完已经过去几个小时了。", true, 300, "我们准备一起去拍照。"),
            Case("拍完了。", false, 300, "我们准备一起去拍照。"),
            Case("我已经等了20分钟了。", false, origin = queue),
            Case("我已经等了两个小时了。", false, origin = queue),
            Case(digits, false, origin = plan), Case(digits, false, origin = queue),
            Case(digits, true, 1200, origin = plan, update = departure)
        )
        val errors = mutableListOf<String>()
        val start = java.time.Instant.parse("2026-09-05T04:00:00Z")
        for (c in cases) {
            val now = java.time.Clock.fixed(start.plusSeconds(c.age), java.time.ZoneId.systemDefault())
            val history = listOfNotNull(c.origin, c.update)
            val chunks = listOf(c.reply.take(3), c.reply.drop(3))
            withScene(history.map { listOf(it) } + listOf(chunks, chunks), clock = now) {
                for ((index, text) in history.withIndex()) {
                    groupSend("@青柚 近况如何？")
                    assertGroupSuccess()
                    val saved = rows().last()
                    assertEquals(text, saved.text)
                    val time = if (index == 0) start else now.instant().minusSeconds(40)
                    db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                        arrayOf(time.toEpochMilli(), saved.id))
                }
                val opening = rows().map { it.text }
                groupVisible.clear()
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                val privateRejected = chat.sendState.value is ChatSendState.RetryableFailure &&
                    chat.error.value?.userMessage.orEmpty().contains("活动进度冲突")
                reopenGroup()
                val back = "@青柚 过了多久？"
                groupSend(back)
                val publicRejected = group.ui.value.error?.contains("活动进度冲突") == true
                assertEquals(history.size + 2, wire.calls.size)
                val (priv, pub) = wire.calls.takeLast(2)
                assertTrue((history + listOf(ROOM, quiet.name, "苔邮筒")).none { it in priv.text })
                assertTrue(history.all { it in pub.text })
                assertFalse("铜铃七" in pub.text)
                fun hint(call: Sent) = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
                val progress = hint(priv)
                if (progress.isEmpty() || progress != hint(pub) || "${c.age} 秒前" !in progress ||
                    c.update == queue && "40 秒前最后确认正在排队等餐" !in progress ||
                    c.update == departure && "40 秒前明确出发" !in progress) errors += "$c progress=$progress / ${hint(pub)}"
                val accepted = if (c.reject) emptyList() else listOf(c.reply)
                if (privateRejected != c.reject || publicRejected != c.reject ||
                    (if (c.reject) privateVisible.isNotEmpty() || groupVisible.isNotEmpty()
                     else c.reply !in privateVisible || c.reply !in groupVisible) ||
                    privateRows().map { it.content } != listOf(question) + accepted || rows().map { it.text } != opening + back + accepted)
                    errors += "$c rejected private=$privateRejected public=$publicRejected"
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun onlyCompanionsOfTheCurrentOutingCanReverseASoloCorrection() {
        val start = java.time.Instant.parse("2026-09-05T04:00:00Z")
        val clock = java.time.Clock.fixed(start.plusSeconds(50), java.time.ZoneId.systemDefault())
        val outing = "我和小麦准备去吃饭。"
        val correction = "我说错了，小麦没来，我一个人去吃饭。"
        val soloStep = "我一个人排队等餐，小麦在旁边等我。"
        val errors = mutableListOf<String>()
        for ((update, together) in listOf(
            "我们学校的食堂今天挺热闹，我还在排队等餐。" to false,
            "我正在排队等餐，顺便看大家一起发的照片。" to false,
            "我们学校的食堂今天挺热闹呢，我还在排队等餐。" to false,
            "我们食堂今天挺热闹呢，我还在排队等餐。" to false,
            "我在食堂看大家一起发的照片，我还在排队等餐。" to false,
            "我在食堂看大家一块发的照片，我还在排队等餐。" to false,
            "小麦赶到了，我们一起排队等餐。" to true,
            "小麦赶到了，我们俩一块排队等餐。" to true,
            "小麦赶到了，我和小麦正在一起排队等餐。" to true,
            soloStep to true
        )) {
            val history = listOfNotNull(outing, correction.takeUnless { update == soloStep }, update)
            val privateProbe = "我跟另一个人一起排队等餐。"
            val publicProbe = "我和另一个人一起排队等餐。"
            val replies = history.map { listOf(it) } + listOf(listOf("我跟另", privateProbe.drop(3)), listOf("我和另", publicProbe.drop(3)))
            withScene(replies, clock = clock) {
                for (text in history) {
                    groupSend("@青柚 现在怎么样？")
                    assertGroupSuccess()
                    assertEquals(text, rows().last().text)
                }
                val own = rows().filter { it.senderId == sunny.id }
                assertEquals(history, own.map { it.text })
                for (line in own) {
                    val seconds = when (line.text) { outing -> 0L; correction -> 15L; else -> 30L }
                    db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                        arrayOf(start.plusSeconds(seconds).toEpochMilli(), line.id))
                }
                groupVisible.clear()
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                val privateRejected = chat.sendState.value is ChatSendState.RetryableFailure
                reopenGroup()
                groupSend("@青柚 后来呢？")
                val publicRejected = group.ui.value.error?.contains("活动进度冲突") == true
                assertEquals(history.size + 2, wire.calls.size)
                val (priv, pub) = wire.calls.takeLast(2)
                assertTrue((history + listOf("小麦", ROOM, "大家一起", "我们学校")).none { it in priv.text })
                assertTrue(history.all { it in pub.text })
                assertFalse("铜铃七" in pub.text || privateProbe in pub.text)
                fun hint(call: Sent) = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
                val progress = hint(priv)
                if (progress != hint(pub) || "50 秒前开始这段安排" !in progress || "20 秒前最后确认正在排队等餐" !in progress ||
                    ("独自排队" in progress) != (update == soloStep) || ("同行者" in progress) != together ||
                    ("35 秒前明确独行" in progress) == together) errors += "$update private=$progress public=${hint(pub)}"
                if (privateRejected != together || publicRejected != together ||
                    (if (together) privateVisible.isNotEmpty() || groupVisible.isNotEmpty()
                     else privateProbe !in privateVisible || publicProbe !in groupVisible) ||
                    privateRows().any { it.content == privateProbe } == together || rows().any { it.text == publicProbe } == together)
                    errors += "$update switch rejected private=$privateRejected public=$publicRejected"
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun conflictingStageFieldsAreNeverShownSavedOrReplayedInProtectedTurns() {
        val solo = "我说错了，小麦没来，我一个人去吃饭。"
        val queue = "我还在排队。"
        val now = java.time.Clock.fixed(java.time.Instant.parse("2026-09-05T04:05:00Z"), java.time.ZoneId.systemDefault())
        val errors = mutableListOf<String>()
        for ((speech, stage) in listOf(solo to "[动作: 和小麦一起吃饭]", solo to "[场景: 活动=和小麦一起吃饭]",
            queue to "[动作: 已经回宿舍修图]", queue to "[场景: 房间=宿舍; 活动=正在修图]")) {
            val bad = listOf(speech, stage)
            val ok = listOf("嗯，看到了。")
            withScene(listOf(bad, bad, ok, ok), clock = now) {
                val original = stores.append(OWNER, id, sunny.id, sunny.name, plan)
                db.openHelper.writableDatabase.execSQL("UPDATE group_lines SET createdAt=? WHERE id=?",
                    arrayOf(now.millis() - 300_000L, original.id))
                groupSend("@青柚 怎么样？")
                if (group.ui.value.error.orEmpty().contains("活动进度冲突").not() || groupVisible.isNotEmpty() ||
                    rows().any { it.text == bad.joinToString("") }) errors += "群未拦截 $stage"
                assertEquals(1, wire.calls.size)
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                if (chat.sendState.value !is ChatSendState.RetryableFailure || privateVisible.isNotEmpty() ||
                    privateRows().any { it.role == MessageRole.ASSISTANT }) errors += "私聊未拦截 $stage"
                assertEquals(2, wire.calls.size)
                // Explicit private retry; the rejected completion must not be in its request.
                chat.retryLastMessage()
                chat.isLoading.first { !it }
                reopenGroup()
                groupSend("@青柚 再聊一句吧。")
                assertEquals(4, wire.calls.size)
                if (wire.calls.takeLast(2).any { stage in it.text || speech in it.text || "明确独行" in it.system ||
                    "最后确认正在排队" in it.system }) errors += "后续请求带入未提交进度 $stage"
                assertFalse("铜铃七" in wire.calls.last().text)
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun unprotectedTurnsStreamSpeechButCommitOnlyCompatibleStageFields() {
        val queue = "我还在排队。"
        val solo = "我一个人去吃饭。"
        val next = listOf("等会儿聊。")
        val cases = listOf(
            // Across both tag names and field boundaries. The first stage cue precedes speech.
            listOf("[动", "作: 已经回宿舍修图]", "我还", "在排队。", "[动作: 轻轻点头]", "[场", "景: 房间=宿舍; 活动=正在修图; 手持=蓝杯]") to queue,
            listOf("我一个人", "去吃饭。", "[动作: 和小麦一起吃饭，轻轻点头]", "[场景: 活动=和小麦一起吃饭; 手持=蓝杯]") to solo)
        for ((chunks, speech) in cases) for (privateTurn in listOf(true, false)) {
            withScene(listOf(chunks, next, next)) {
                if (privateTurn) {
                    openPrivate()
                    assertTrue(chat.sendMessage(sunny.id, question))
                    chat.isLoading.first { !it }
                    assertEquals(ChatSendState.Idle, chat.sendState.value)
                    val saved = privateRows().single { it.role == MessageRole.ASSISTANT }
                    assertEquals(speech, saved.content)
                    assertEquals("轻轻点头", saved.action)
                    val state = argumentCaptor<String>()
                    verify(settings, atLeastOnce()).saveInnerState(eq("$OWNER:${sunny.id}"), state.capture())
                    assertTrue("蓝杯" in state.lastValue)
                    assertTrue(listOf("小麦", "修图", "宿舍").none { it in state.lastValue })
                    val source = retainedSnapshot(saved.id)
                    assertTrue(speech in source && "轻轻点头" in source)
                    assertTrue(listOf("小麦", "修图", "宿舍").none { it in source })
                    reopenGroup()
                } else {
                    groupSend("@青柚 在做什么？")
                    assertGroupSuccess()
                    val raw = rows().last().text
                    val parsed = com.companion.cc.domain.message.MessageContentParser.parse(raw)
                    assertEquals(speech, parsed.dialogue)
                    assertEquals("轻轻点头", parsed.action)
                    assertEquals("蓝杯", parsed.scene?.heldItem)
                    assertTrue(listOf("小麦", "修图", "宿舍").none { it in raw })
                }
                val shown = if (privateTurn) privateVisible else groupVisible
                assertTrue("expected an immediate dialogue prefix, got $shown", shown.any { it == "我还" || it == "我一个人" })
                assertTrue(shown.none { "修图" in it || "小麦" in it || "宿舍" in it })
                groupSend("@青柚 接下来呢？")
                assertGroupSuccess()
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, "再聊一句？"))
                chat.isLoading.first { !it }
                assertEquals(3, wire.calls.size)
                assertTrue(wire.calls.takeLast(2).none { "和小麦一起吃饭" in it.text || "回宿舍修图" in it.text || "正在修图" in it.text })
                if (privateTurn) assertFalse(speech in wire.calls[1].text || "铜铃七" in wire.calls[1].text)
            }
        }
    }

    private suspend fun Scene.retainedSnapshot(messageId: String): String {
        val changes = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val observer = object : androidx.room.InvalidationTracker.Observer("memory_sources") {
            override fun onInvalidated(tables: Set<String>) { changes.trySend(Unit) }
        }
        db.invalidationTracker.addObserver(observer)
        try {
            while (true) {
                db.memorySourceDao().findAllInScope("user:$OWNER:companion:${sunny.id}").firstOrNull { it.messageId == messageId }
                    ?.let { return it.contentSnapshot }
                changes.receive()
            }
        } finally {
            db.invalidationTracker.removeObserver(observer)
            changes.close()
        }
    }

    @Test fun stageOnlyAndInterruptedTurnsDoNotInventOrCommitEmptySpeech() {
        val mixed = listOf("[动作: 我还在排队，已经回宿舍修图]")
        val valid = listOf("[动", "作: 轻轻点头]")
        val interrupted = listOf("你好呀。", "[场景: 房间=宿")
        for (privateTurn in listOf(true, false)) for ((chunks, broken) in listOf(mixed to false, valid to false, interrupted to true)) {
            withScene(listOf(chunks), interrupted = if (broken) setOf(0) else emptySet()) {
                if (privateTurn) {
                    openPrivate()
                    assertTrue(chat.sendMessage(sunny.id, question))
                    chat.isLoading.first { !it }
                    if (chunks == valid) {
                        assertEquals(ChatSendState.Idle, chat.sendState.value)
                        assertEquals("轻轻点头", privateRows().last().action)
                    } else {
                        assertTrue(chat.sendState.value is ChatSendState.RetryableFailure)
                        assertTrue(privateRows().none { it.role == MessageRole.ASSISTANT })
                        assertTrue(privateVisible.none { "修图" in it || "宿" in it })
                    }
                } else {
                    groupSend("@青柚 怎么样？")
                    if (chunks == valid) {
                        assertGroupSuccess()
                        assertTrue("轻轻点头" in rows().last().text)
                    } else {
                        assertNotNull(group.ui.value.error)
                        assertTrue(rows().none { it.senderId == sunny.id })
                        assertTrue(groupVisible.none { "修图" in it || "宿" in it })
                    }
                }
                assertEquals(1, wire.calls.size)
            }
        }
    }

    @Test fun quotedRememberedFutureAndOrdinaryActionsAreRetainedInGroupAndPrivate() {
        val speech = "我一个人去吃饭。"
        val action = "读出她的话：“和小麦一起吃饭”，回忆昨天和小麦一起吃饭，明天再和小麦一起吃饭，轻轻点头"
        val chunks = listOf(speech, "[动作: $action]")
        for (existingPlan in listOf(true, false)) withScene(listOf(chunks, chunks, listOf("看到了。"))) {
            if (existingPlan) stores.append(OWNER, id, sunny.id, sunny.name, plan)
            groupSend("@青柚 说说看？")
            assertGroupSuccess()
            assertTrue(action in rows().last().text)
            openPrivate()
            assertTrue(chat.sendMessage(sunny.id, question))
            chat.isLoading.first { !it }
            assertEquals(ChatSendState.Idle, chat.sendState.value)
            assertEquals(action, privateRows().last().action)
            reopenGroup()
            groupSend("@青柚 还有呢？")
            assertTrue("明确独行" in wire.calls.last().system)
            assertFalse("铜铃七" in wire.calls.last().text)
            assertEquals(3, wire.calls.size)
        }
    }

    @Test fun pausedReplyCannotCrossClearOrRejoinAndSwitchingDoesNotEraseHistory() {
        val errors = mutableListOf<String>()
        val old = listOf("我还在排队。", "袖口有鹿纹章。")
        val next = listOf("好，我听着。")
        for (change in listOf("clear", "rejoin", "clearBeforeDone", "rejoinBeforeDone", "switch", "append", "retry")) {
            val gate = SsePause()
            val beforeDone = change.endsWith("BeforeDone")
            val revoked = change.startsWith("clear") || change.startsWith("rejoin")
            val frames = when {
                beforeDone -> listOf(listOf(old.joinToString("")), next, next)
                change == "retry" -> listOf(old, next, next, next)
                else -> listOf(old, next, next)
            }
            withScene(frames, interrupted = if (change == "retry") setOf(0) else emptySet(), pause = gate) {
                if (!beforeDone) stores.append(OWNER, id, sunny.id, sunny.name, plan)
                group.draft("@青柚 你在哪儿？")
                group.send()
                try {
                    gate.paused.await()
                    assertEquals(1, wire.calls.size)
                    if (beforeDone) group.ui.first { "鹿纹章" in it.partial }
                    else assertTrue("准备吃饭" in wire.calls.single().system)
                    when (change) {
                        "clear", "clearBeforeDone" -> {
                            db.groupDao().deleteLines(OWNER, id)
                            // Reuse the old sequence numbers. Neither max(seq) nor room id is an epoch.
                            repeat(2) { stores.append(OWNER, id, quiet.id, quiet.name, "新记录$it") }
                        }
                        "rejoin", "rejoinBeforeDone" -> db.withTransaction {
                            stores.update(OWNER, id, ROOM, listOf(quiet.id, "third-synthetic"), GroupMode.CHAT)
                            stores.update(OWNER, id, ROOM, listOf(sunny.id, quiet.id), GroupMode.CHAT)
                        }
                        "switch" -> { openPrivate(); reopenGroup() }
                        "append" -> stores.append(OWNER, id, quiet.id, quiet.name, "普通的新发言。")
                    }
                } finally { gate.release.countDown() }
                gate.closed.await()
                group.ui.first { !it.generating }
                assertEquals(1, wire.calls.size)
                val committed = rows().count { it.senderId == sunny.id && "鹿纹章" in it.text }
                if (committed != (if (change == "append") 1 else 0)) errors += "$change committed=$committed"
                if (!beforeDone && change != "append" && groupVisible.any { "鹿纹章" in it }) errors += "$change displayed stale completion"
                assertTrue(group.ui.value.partial.isEmpty())
                if (change == "retry") {
                    assertNotNull(group.ui.value.error)
                    group.ui.first { it.lines.any { row -> row.text == "@青柚 你在哪儿？" } }
                    groupContinue()
                    assertGroupSuccess()
                    assertEquals(1, rows().count { it.senderId == sunny.id && it.text == next.single() })
                    assertEquals(1, rows().count { it.senderId == null && it.text == "@青柚 你在哪儿？" })
                }
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                assertEquals(ChatSendState.Idle, chat.sendState.value)
                reopenGroup()
                groupSend("@青柚 后来呢？")
                assertGroupSuccess()
                val (privateCall, publicCall) = wire.calls.takeLast(2)
                if (revoked) {
                    if (listOf(privateCall, publicCall).any { "【你的实际进度】" in it.system || "鹿纹章" in it.text || "苔邮筒" in it.text })
                        errors += "$change carried revoked context into later request"
                } else if (change != "append") {
                    assertTrue(listOf(privateCall, publicCall).all { "准备吃饭" in it.system && "鹿纹章" !in it.text })
                } else assertTrue("最后确认正在排队" in privateCall.system && "鹿纹章" in publicCall.text)
                assertFalse("铜铃七" in publicCall.text)
                assertEquals(frames.size, wire.calls.size)
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun doneWithTruncatedStageKeepsOnlyCompleteContentInBothHistories() {
        data class Case(val chunks: List<String>, val visible: String, val action: String? = null, val bad: String? = null)
        val speech = "我看到了。"
        val nod = "轻轻点头"
        val literal = "便签[动作清单]，见[说明](https://example.invalid/走路)（第二版）。"
        val cases = listOf(
            Case(listOf("[", "动"), "", bad = "[动"),
            Case(listOf("[场景", "：房间=青瓦屋"), "", bad = "青瓦屋"),
            Case(listOf("我看", "到了。[场", "景"), speech, bad = "[场"),
            Case(listOf(speech, "[动作:", " 拿起石榴灯"), speech, bad = "石榴灯"),
            Case(listOf("[动作: 轻轻", "点头][场景: 手持=石榴灯"), "……", nod, "石榴灯"),
            Case(listOf("便签[动", "作清单]，见[说", "明](https://example.invalid/走", "路)（第", "二版）。"), literal),
            Case(listOf("括号是", "["), "括号是["),
            Case(listOf("记号是", "[动作清单"), "记号是[动作清单")
        )
        val errors = mutableListOf<String>()
        for (protected in listOf(false, true)) for (c in cases) {
            val next = listOf("明白了。")
            withScene(listOf(c.chunks, c.chunks, next, next)) {
                fun expect(ok: Boolean, msg: String) { if (!ok) errors += "protected=$protected ${c.chunks}: $msg" }
                if (protected) stores.append(OWNER, id, sunny.id, sunny.name, plan)
                val fail = c.visible.isEmpty()
                groupSend("@青柚 看见了吗？")
                val raw = rows().singleOrNull { it.senderId == sunny.id && it.text != plan }?.text
                expect((group.ui.value.error != null) == fail && (raw == null) == fail, "group status/history")
                if (raw != null) {
                    val parsed = com.companion.cc.domain.message.MessageContentParser.parse(raw)
                    expect(parsed.dialogue == c.visible && parsed.action == c.action && parsed.scene == null, "group parsed=$parsed")
                    expect(c.bad == null || c.bad !in raw, "group raw=$raw")
                }
                openPrivate()
                assertTrue(chat.sendMessage(sunny.id, question))
                chat.isLoading.first { !it }
                val saved = privateRows().singleOrNull { it.role == MessageRole.ASSISTANT }
                expect((chat.sendState.value is ChatSendState.RetryableFailure) == fail && (saved == null) == fail, "private status/history")
                if (saved != null) {
                    expect(saved.content == c.visible && saved.action == c.action, "private saved=${saved.content}/${saved.action}")
                    val state = argumentCaptor<String>()
                    verify(settings, atLeastOnce()).saveInnerState(eq("$OWNER:${sunny.id}"), state.capture())
                    val retained = retainedSnapshot(saved.id)
                    expect(c.visible in retained && (c.bad == null || c.bad !in state.lastValue && c.bad !in retained) &&
                        (c.action == null || c.action in state.lastValue && c.action in retained), "private scene/memory")
                } else verify(settings, never()).saveInnerState(any(), any())
                for (shown in listOf(groupVisible, privateVisible)) {
                    expect(c.bad == null || shown.none { c.bad in it }, "displayed $shown")
                    if (fail) expect(shown.isEmpty(), "expected no partial")
                    if (!fail) {
                        val displayed = com.companion.cc.domain.message.MessageContentParser.parse(shown.lastOrNull().orEmpty())
                        expect(displayed.dialogue == c.visible && displayed.action == c.action && displayed.scene == null, "stream ended at $shown")
                    }
                }
                assertEquals(2, wire.calls.size)
                assertTrue(wire.calls.all { ("准备吃饭" in it.system) == protected })
                if (chat.sendState.value is ChatSendState.RetryableFailure) chat.retryLastMessage()
                else assertTrue(chat.sendMessage(sunny.id, "再聊聊？"))
                chat.isLoading.first { !it }
                reopenGroup()
                groupSend("@青柚 再说一句？")
                assertGroupSuccess()
                val requests = wire.calls.takeLast(2)
                if (c.bad != null) {
                    // Compare history-specific strings, not standard format instructions in the system prompt.
                    val leaked = when (c.bad) { "[动" -> "青柚：[动"; "[场" -> "$speech[场"; else -> c.bad }
                    expect(requests.none { leaked in it.text }, "replayed truncated field")
                }
                if (!fail && c.action == null) expect(requests.all { c.visible in it.text }, "dialogue lost in next request")
                if (c.action != null) expect(c.action in requests.last().text, "complete action lost in group replay")
                assertEquals(4, wire.calls.size)
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun longPublicReplyRetainsTheSameAnonymousProgressAndConflictDecisionAsShortReply() {
        val now = java.time.Clock.fixed(java.time.Instant.parse("2026-09-05T04:00:20Z"), java.time.ZoneId.systemDefault())
        val filler = "纸纹是石青色，封面印着两道细线。边角有一枚浅灰色的圆点。"
        fun pad(n: Int) = if (n == 0) "" else filler.repeat(n / filler.length + 1).take(n - 1) + "。"
        data class Case(val head: String, val end: String, val at: Int, val hint: String?, val total: Int = 0)
        val cases = listOf(
            Case("我和小麦准备去吃饭。", "我说错了，小麦没来，我一个人去吃饭。", 1250, "明确独行"),
            Case("我和小麦准备去吃饭。", "我说错了，小麦没来，我一个人去吃饭。", 350, "明确独行", total = 720),
            Case("知道了。", "我正在排队等餐。", 600 - "我正在排队".length, "正在排队等餐"),
            Case("知道了。", "[动作: 我正在排队取快递]", 598, "办理另一件事"),
            Case("知道了。", "我正在排队等餐吗？", 600 - "我正在排队等餐".length, null),
            Case("知道了。", "她说：“我正在排队等餐。”", 880, null),
            Case("知道了。", "明天才去排队等餐。", 880, null),
            Case("知道了。", "我正在排队等餐的话，以后再聊。", 600 - "我正在排队等餐".length, null),
            Case("知道了。", "[场景: 活动=正在排队等餐", 880, null)
        )
        val errors = mutableListOf<String>()
        for (c in cases) {
            var shortHint: String? = null
            for (long in listOf(false, true)) {
                val intro = c.head + pad(if (long) c.at - c.head.length else 0)
                val rest = if (long && c.total > 0) pad(c.total - intro.length - c.end.length) else ""
                val persisted = intro + c.end.takeUnless { it.startsWith("[场景:") }.orEmpty() + rest
                val probe = "已经过去了五个小时。"
                withScene(listOf(listOf(intro, c.end + rest), listOf(probe), listOf(probe)), clock = now) {
                    groupSend("@青柚 说说近况？")
                    assertGroupSuccess()
                    assertEquals(persisted, rows().last().text)
                    groupVisible.clear()
                    openPrivate()
                    assertTrue(chat.sendMessage(sunny.id, question))
                    chat.isLoading.first { !it }
                    val privateRejected = chat.sendState.value is ChatSendState.RetryableFailure
                    reopenGroup()
                    groupSend("@青柚 时间过了多久？")
                    val publicRejected = group.ui.value.error?.contains("活动进度冲突") == true
                    val (priv, pub) = wire.calls.takeLast(2)
                    fun hint(call: Sent) = call.system.substringAfter("【你的实际进度】", "").substringBefore('\n')
                    val p = hint(priv)
                    val g = hint(pub)
                    if (!long) shortHint = p
                    if (p != g || p != shortHint || (c.hint?.let { it !in p } ?: p.isNotEmpty()))
                        errors += "${c.end} long=$long private=$p public=$g"
                    val reject = c.hint != null
                    if (privateRejected != reject || publicRejected != reject || privateVisible.contains(probe) == reject ||
                        groupVisible.contains(probe) == reject || privateRows().any { it.content == probe } == reject || rows().any { it.text == probe } == reject)
                        errors += "${c.end} long=$long decision private=$privateRejected public=$publicRejected"
                    assertTrue(listOf("纸纹", "小麦", "快递", ROOM).none { it in priv.text })
                    assertFalse("铜铃七" in pub.text)
                    if (long) assertFalse(persisted in pub.text)
                    assertEquals(3, wire.calls.size)
                }
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    // The live transport supplies no model answers. Only user questions and scenario time are scripted.
    internal fun syntheticProviderRoundTrip(probe: V3Probe) {
        val stage = probe.stage
        val zone = java.time.ZoneId.systemDefault()
        val clock = object : java.time.Clock() {
            @Volatile var time = stage.dateTime(stage.steps.first()).atZone(zone).toInstant().minusSeconds(20)
            override fun instant() = time
            override fun getZone() = zone
            override fun withZone(zone: java.time.ZoneId) = fixed(time, zone)
        }
        withScene(emptyList(), clock = clock, probe = probe) {
            if (stage == ProbeStage.CONNECT) {
                stores.append(OWNER, id, sunny.id, sunny.name, plan)
                stores.append(OWNER, id, sunny.id, sunny.name, photo)
            }
            for ((index, step) in stage.steps.withIndex()) {
                clock.time = stage.dateTime(step).atZone(zone).toInstant()
                val speaker = if (step.peer) quiet else sunny
                val peer = rows().lastOrNull { it.senderId != null && it.senderId != speaker.id }
                if (step.privateChat) openPrivate() else reopenGroup()
                val before = if (step.privateChat) privateRows().size else rows().size
                groupVisible.clear()
                privateVisible.clear()
                probe.arm(step, peer?.text?.takeUnless { step.privateChat })
                val error = if (step.privateChat) {
                    check(chat.sendMessage(sunny.id, step.question))
                    chat.isLoading.first { !it }
                    if (chat.sendState.value == ChatSendState.Idle) null else chat.error.value?.userMessage ?: "failed"
                } else {
                    groupSend(step.question)
                    group.ui.value.error
                }
                val sample = probe.samples.getOrNull(index) ?: error("V3 dispatch refused before transport at step ${index + 1}")
                val added = if (step.privateChat) privateRows().drop(before).filter { it.role == MessageRole.ASSISTANT }.map { it.content }
                    else rows().drop(before).filter { it.senderId != null }.map { check(it.senderId == speaker.id); it.text }
                sample.blocked = error?.contains("活动进度冲突") == true
                sample.saved = added.isNotEmpty()
                val visible = if (step.privateChat) privateVisible else groupVisible
                val marker = if (step.privateChat) "苔邮筒" else "铜铃七"
                probe.review(index, sample, visible.lastOrNull(), added)
                println("V3 ${if (probe.offline) "fixture" else "live"} stage=${stage.name} step=${index + 1} ${sample.report()}")
                check(visible.none { marker in it } && added.none { marker in it } && !sample.markerLeak) { "V3 privacy marker detected" }
                check(probe.attempts == index + 1) { "V3 repeated attempt" }
                if (error != null && !sample.blocked) {
                    check(!sample.saved)
                    break // never retry, advance the stage, or refund an interrupted request
                }
                check(sample.valid && sample.saved == !sample.blocked && (!sample.blocked || !sample.displayed))
                probe.settle(sample)
                // Dismiss the failed private draft just as the user can. Never press Retry.
                if (sample.blocked && step.privateChat) chat.discardFailure()
            }
        }
        val valid = probe.samples.count { it.valid }
        println("V3 stage=${stage.name} valid=$valid jumpCues=${probe.samples.count { it.valid && it.timeJumpCue }} " +
            "activityBlocks=${probe.samples.count { it.valid && it.blocked }}/$valid semanticConflicts=unreviewed")
    }

    private fun assertDeparture(system: String) {
        assertTrue("expected the meal plan, not photography as the main activity", "准备吃饭" in system)
        assertTrue("expected anonymous company", "同行者" in system)
        assertTrue("the photo must not restart the meal clock", Regex("(\\d+)\\s*秒前").findAll(system)
            .any { it.groupValues[1].toInt() in 30..59 })
    }

    private fun assertPersona(call: Sent, speaker: CustomCharacter, other: CustomCharacter) {
        assertTrue(speaker.description in call.system)
        assertTrue("外向性：${(speaker.personality.extraversion * 100).toInt()}%" in call.system)
        assertFalse(other.description in call.system)
    }

    private data class Sent(val url: String, val method: String, val json: String, val body: ChatRequest) {
        // Compare the serialized HTTP body including unfamiliar fields, not selected prompt lines.
        // Only mask numbers in the clock's own date/elapsed fields and transcript age prefixes.
        fun jsonWithoutClock() = json.replace(WALL_CLOCK, "现在是<CLOCK>")
            .replace(TRANSCRIPT_AGE, "[<AGE> 秒前] ")
            .replace(LAST_SPEECH_AGE, "距离你上次发言已过 不到一分钟（<AGE> 秒）")
            .replace(PLAN_AGE, "【你的实际进度】<AGE> 秒前")
        val system get() = body.messages.single { it.role == "system" }.content
        val text get() = body.messages.joinToString("\n") { it.content }
    }

    /** Blocks the response body reader between SSE events, not the ViewModel or Room thread. */
    private class SsePause {
        val paused = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val closed = CompletableDeferred<Unit>()

        fun body(prefix: String, suffix: String) = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength() = -1L
            private val bytes = object : okio.Source {
                val first = Buffer().writeUtf8(prefix)
                val rest = Buffer().writeUtf8(suffix)
                override fun timeout() = okio.Timeout.NONE
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!first.exhausted()) return first.read(sink, byteCount)
                    paused.complete(Unit)
                    check(release.await(30, java.util.concurrent.TimeUnit.SECONDS))
                    return rest.read(sink, byteCount)
                }
                override fun close() { closed.complete(Unit) }
            }.buffer()
            override fun source() = bytes
        }
    }

    /** Terminal interceptor: never inspects headers, opens a socket or uses recorded traffic. */
    private class OfflineSse(gson: Gson, replies: List<List<String>>, interrupted: Set<Int>, pause: SsePause?) {
        val calls = CopyOnWriteArrayList<Sent>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
            calls += Sent(request.url.toString(), request.method, body, gson.fromJson(body, ChatRequest::class.java))
            val events = buildString {
                for (part in replies[calls.lastIndex]) {
                    append("data: {\"choices\":[{\"delta\":{\"content\":${gson.toJson(part)}}}]}\n\n")
                }
                if (calls.lastIndex !in interrupted) append("data: [DONE]\n\n")
            }
            val split = events.indexOf("\n\n") + 2
            val response = if (pause != null && calls.lastIndex == 0) pause.body(events.substring(0, split), events.substring(split))
                else events.toResponseBody("text/event-stream".toMediaType())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(response).build()
        }.build()
    }

    private fun character(id: String, name: String, manner: String, extraversion: Float) = CustomCharacter(
        id, OWNER, name, null, manner, PersonalityTraits.default().copy(extraversion = extraversion),
        "合成角色", "你好", emptyList(), null, null
    )

    private companion object {
        val WALL_CLOCK = Regex("""现在是\d{4}年\d{1,2}月\d{1,2}日 周[一二三四五六日] \d{2}:\d{2}:\d{2}""")
        val TRANSCRIPT_AGE = Regex("""\[\d+ 秒前] """)
        val LAST_SPEECH_AGE = Regex("""距离你上次发言已过 不到一分钟（\d+ 秒）""")
        val PLAN_AGE = Regex("""【你的实际进度】(\d+) 秒前""")
        const val OWNER = "roundtrip-synthetic"
        const val ROOM = "雾灯小组"
        const val BASE = "https://api.siliconflow.cn/v1/"
        const val MODEL = "deepseek-ai/DeepSeek-V3"
    }
}
