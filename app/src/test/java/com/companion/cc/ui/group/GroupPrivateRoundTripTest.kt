package com.companion.cc.ui.group

import androidx.lifecycle.viewModelScope
import androidx.room.Room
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
        client: OkHttpClient? = null, credential: String = "synthetic-offline", play: suspend Scene.() -> T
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
            on { cloudConfigFlow } doReturn flowOf(CloudConfig(credential, BASE, MODEL))
            on { baseUrlFlow } doReturn flowOf(BASE)
            on { userAvatarFlow } doReturn flowOf(null)
            onBlocking { isConversationMuted(any(), any()) } doReturn true
        }
        val loader = mock<CompanionConfigLoader> { on { getEnabledCompanions() } doReturn emptyList() }
        val catalog = DefaultCharacterCatalog(users, characters, loader, mock())
        val resolver = DefaultCharacterPromptResolver(loader, users, characters)
        val gson = Gson()
        val wire = OfflineSse(gson, replies)
        val models = mock<LocalModelRepository>()
        val engine = mock<LocalInferenceEngine>()
        val api = mock<SiliconFlowApi>()
        val router = TextGenerationRouter(settings, models, engine, StreamChatService(client ?: wire.client, gson), api)
        val group = GroupViewModel(users, stores, catalog, GroupResponder(resolver, catalog, router, clock), settings)
        val events = EventTracker(db.userEventDao(), gson)
        val personalities = PersonalityManager(loader, events)
        val emotion = EmotionalEngine()
        val inner = InnerStateRepository(settings, gson)
        val memory = MemoryRepository(db, db.memorySourceDao(), db.memoryReviewDao(), db.memoryNodeDao(),
            db.memoryEvidenceDao(), db.memoryVersionDao(), db.memoryRelationDao(), db.memoryRetrievalDao())
        val chat = ChatViewModel(
            getMessagesUseCase = GetMessagesUseCase(messages), streamSendMessageUseCase = StreamSendMessageUseCase(router),
            detectEmotionUseCase = mock(), messageRepository = messages, history = ChatHistoryRepository(db.messageDao()),
            groups = stores, memoryManagementUseCase = mock(), memoryRepository = memory, captureSettings = mock(),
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
            withTimeout(45_000) {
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
                app.launch(Dispatchers.Unconfined) { group.ui.collect { if (it.partial.isNotEmpty()) groupVisible += it.partial } }
                app.launch(Dispatchers.Unconfined) { chat.activeStream.collect { if (!it?.text.isNullOrEmpty()) privateVisible += it!!.text } }
                Scene(db, stores, messages, id, group, chat, wire, groupVisible, privateVisible).play().also {
                    assertTrue(wire.calls.all { it.url == "${BASE}chat/completions" && it.method == "POST" &&
                        it.body.model == MODEL && it.body.stream })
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
        val groupVisible: MutableList<String>, val privateVisible: MutableList<String>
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
            val ids = rows().map { it.id }
            group.select(id)
            group.ui.first { it.lines.map { row -> row.id } == ids }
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
        return withScene(replies) {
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
                arrayOf(System.currentTimeMillis() - 22_000L, id)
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

    // Called by the separately selected live probe. No user database, settings, logs or app data.
    internal fun syntheticProviderRoundTrip(client: OkHttpClient, credential: String) =
        withScene(emptyList(), client = client, credential = credential) {
            stores.append(OWNER, id, sunny.id, sunny.name, plan)
            stores.append(OWNER, id, sunny.id, sunny.name, photo)
            openPrivate()
            assertTrue(chat.sendMessage(sunny.id, question))
            chat.isLoading.first { !it }
            assertTrue("private turn did not complete", chat.sendState.value == ChatSendState.Idle)
            assertTrue(privateRows().last().role == MessageRole.ASSISTANT)
            reopenGroup()
            groupSend("@青柚 你在路上看到了什么？")
            assertTrue("public turn did not complete", group.ui.value.error == null)
            assertEquals(sunny.id, rows().last().senderId)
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

    /** Terminal application interceptor: captures only the request body and public endpoint.
     * Never inspects headers, opens a socket, calls proceed(), or uses recorded traffic. */
    private class OfflineSse(gson: Gson, replies: List<List<String>>) {
        val calls = CopyOnWriteArrayList<Sent>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
            calls += Sent(request.url.toString(), request.method, body, gson.fromJson(body, ChatRequest::class.java))
            val events = buildString {
                for (part in replies[calls.lastIndex]) {
                    append("data: {\"choices\":[{\"delta\":{\"content\":${gson.toJson(part)}}}]}\n\n")
                }
                append("data: [DONE]\n\n")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(events.toResponseBody("text/event-stream".toMediaType())).build()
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
