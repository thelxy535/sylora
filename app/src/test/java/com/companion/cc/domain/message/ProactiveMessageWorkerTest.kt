package com.companion.cc.domain.message

import android.content.Context
import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.api.StreamChatService
import com.companion.cc.data.repository.MessageRepositoryImpl
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.ResolvedCharacterPrompt
import com.companion.cc.domain.group.GroupMode
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.LocalInferenceEngine
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.model.Attitude
import com.companion.cc.domain.model.CompanionConfig
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.EmotionalStateCodec
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.PersonalityConfig
import com.companion.cc.domain.model.Prompts
import com.companion.cc.domain.repository.LocalModelRepository
import com.companion.cc.domain.usecase.SendMessageUseCase
import java.time.Clock
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ProactiveMessageWorkerTest {
    private val now = ZonedDateTime.parse("2026-02-03T14:00:00Z")
    private val user = Message("1", "u", "c", MessageRole.USER, "今天很开心", now.minusHours(26).toInstant().toEpochMilli())
    private val reply = user.copy(id = "2", role = MessageRole.ASSISTANT, content = "我也是。", timestamp = user.timestamp + 1000)
    private val settings = mock<SettingsManager>()
    private val inner = mock<InnerStateRepository>()
    private val local = mock<LocalInferenceEngine>()
    private val remote = mock<SiliconFlowApi>()
    private val stream = mock<StreamChatService>()
    private lateinit var database: AppDatabase
    private lateinit var messages: MessageRepositoryImpl
    private lateinit var worker: ProactiveMessageWorker

    @Before fun setUp() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        messages = MessageRepositoryImpl(database.messageDao())
        messages.saveMessages(listOf(user, reply))
        val identity = mock<CurrentUserProvider>()
        whenever(identity.requireUserId()).thenReturn("u")
        whenever(settings.isNotificationEnabled()).thenReturn(true)
        whenever(settings.isConversationMuted("u", "c")).thenReturn(false)
        whenever(settings.quietHours()).thenReturn(22 to 8)
        whenever(settings.localModelIdFlow).thenReturn(MutableStateFlow("local"))
        val saved = EmotionalState.default().copy(attitude = Attitude.COLD, timestamp = System.currentTimeMillis() - 72 * HOUR_MS)
        whenever(settings.loadEmotionSnapshot("u:c")).thenReturn(EmotionalStateCodec.encode(saved))
        whenever(inner.load("u", "c")).thenReturn(InnerState(relationshipStage = "亲近", lifeThread = "上次在看书"))
        val config = mock<CompanionConfig>()
        val personality = mock<PersonalityConfig>()
        whenever(personality.background).thenReturn("物种：人类")
        whenever(config.personality).thenReturn(personality)
        whenever(config.prompts).thenReturn(Prompts("角色", emptyList(), emptyList(), emptyList()))
        whenever(config.name).thenReturn("同伴")
        val resolver = mock<CharacterPromptResolver>()
        whenever(resolver.resolve("c")).thenReturn(ResolvedCharacterPrompt(config))
        val assembler = mock<CharacterReplyAssembler>()
        whenever(assembler.assemble("角色", "u", "c", "", false)).thenReturn("角色")
        val models = mock<LocalModelRepository>()
        whenever(models.getModel("local")).thenReturn(LocalModel("local", "model", "test.gguf", 1, "hash", 1024, 1))
        val send = SendMessageUseCase(TextGenerationRouter(settings, models, local, stream, remote))
        worker = TestListenableWorkerBuilder<ProactiveMessageWorker>(context).setWorkerFactory(object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                ProactiveMessageWorker(appContext, workerParameters, identity, database, messages, resolver, assembler, send, mock(), inner, settings)
        }).build()
    }

    @After fun close() = database.close()

    private suspend fun recordRun(at: ZonedDateTime, speaker: String = "c", mode: GroupMode = GroupMode.CHAT) {
        val groups = GroupStore(database, Clock.fixed(at.toInstant(), at.zone))
        val room = groups.create("u", "跑步群", listOf("c", "other"), mode)
        groups.append("u", room, speaker, "同伴", "我刚跑了五公里。")
    }

    @Test fun `recent exertion defers generation and offline contact without spending the budget`() = runBlocking {
        recordRun(now)
        worker.checkForContact { now }
        verifyNoInteractions(local, remote, stream)
        assertEquals(listOf(user, reply), messages.getAllMessagesOnce("u", "c"))

        whenever(local.stream(any(), any(), any())).thenReturn(flow { emit("想到一本新书。") })
        worker.checkForContact { now.plusHours(3) }
        verify(local).stream(any(), any(), any())
        assertEquals("proactive", messages.getAllMessagesOnce("u", "c").last().origin)
    }

    @Test fun `new exertion during generation invalidates the draft even with unchanged private history`() = runBlocking {
        var time = now
        whenever(local.stream(any(), any(), any())).thenReturn(flow {
            time = now.plusMinutes(1)
            recordRun(time)
            emit("想到一本新书。")
        })
        worker.checkForContact { time }
        verify(local).stream(any(), any(), any())
        assertEquals(listOf(user, reply), messages.getAllMessagesOnce("u", "c"))
    }

    @Test fun `another speaker and fictional exertion do not defer private contact`() = runBlocking {
        recordRun(now, speaker = "other")
        recordRun(now, mode = GroupMode.STORY)
        whenever(local.stream(any(), any(), any())).thenReturn(flow { emit("想到一本新书。") })
        worker.checkForContact { now }
        verify(local).stream(any(), any(), any())
        assertEquals("proactive", messages.getAllMessagesOnce("u", "c").last().origin)
    }

    @Test fun `cold start decays privately and local failure only permits one offline note`() = runBlocking {
        whenever(local.stream(any(), any(), any())).thenReturn(flow { error("本机加载失败") })
        worker.checkForContact { now }
        worker.checkForContact { now.plusDays(2) }
        val records = messages.getAllMessagesOnce("u", "c")
        assertEquals(listOf(user, reply), records.take(2))
        assertEquals("proactive", records.drop(2).single().origin)
        verify(local).stream(any(), any(), any())
        verifyNoInteractions(remote, stream)
        verify(inner, never()).save(any(), any(), any())
        verify(settings, never()).saveEmotionSnapshot(any(), any())
    }

    @Test fun `new foreground message during generation invalidates draft`() = runBlocking {
        val incoming = user.copy(id = "3", timestamp = now.toInstant().toEpochMilli())
        whenever(local.stream(any(), any(), any())).thenReturn(flow {
            messages.saveMessage(incoming)
            emit("想到一本新书。")
        })
        worker.checkForContact { now }
        assertEquals(listOf(user, reply, incoming), messages.getAllMessagesOnce("u", "c"))
        verify(inner, never()).save(any(), any(), any())
    }

    @Test fun `notification opt out and entering quiet hours both prevent insertion`() = runBlocking {
        whenever(settings.isNotificationEnabled()).thenReturn(false, true)
        worker.checkForContact { now }
        verifyNoInteractions(local)
        whenever(local.stream(any(), any(), any())).thenReturn(flow { emit("书翻到了下一页。") })
        whenever(settings.quietHours()).thenReturn(22 to 8, 14 to 17)
        worker.checkForContact { now }
        verify(local).stream(any(), any(), any())
        assertEquals(listOf(user, reply), messages.getAllMessagesOnce("u", "c"))
    }

    @Test fun `mute before or during generation prevents a proactive message`() = runBlocking {
        whenever(settings.isConversationMuted("u", "c")).thenReturn(true, false, false, true)
        worker.checkForContact { now }
        verifyNoInteractions(local)
        whenever(local.stream(any(), any(), any())).thenReturn(flow { emit("想到了一本新书。") })
        worker.checkForContact { now }
        verify(local).stream(any(), any(), any())
        assertEquals(listOf(user, reply), messages.getAllMessagesOnce("u", "c"))
    }

    @Test fun `cancellation cannot turn into an offline notification`() = runBlocking {
        whenever(local.stream(any(), any(), any())).thenReturn(flow { throw CancellationException() })
        assertTrue(runCatching { worker.checkForContact { now } }.exceptionOrNull() is CancellationException)
        assertEquals(listOf(user, reply), messages.getAllMessagesOnce("u", "c"))
    }
}
