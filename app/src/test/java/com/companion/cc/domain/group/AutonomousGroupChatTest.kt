package com.companion.cc.domain.group

import androidx.room.Room
import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.*
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.*
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AutonomousGroupChatTest {
    private lateinit var db: AppDatabase
    private lateinit var room: String
    private val store get() = GroupStore(db, at(0))
    private val catalog = mock<CharacterCatalog>()
    private val resolver = mock<CharacterPromptResolver>()
    private val responder = mock<GroupResponder>()
    private val identity = mock<CurrentUserProvider>()
    private val states = mock<InnerStateRepository>()
    private val settings = mock<SettingsManager>()
    private val selection = MutableStateFlow<String?>("local")
    private val ids = listOf("muse", "xiaocan")
    private val atNoon = Instant.parse("2026-05-05T14:00:00Z")
    private fun at(h: Long) = Clock.fixed(atNoon.plusSeconds(3600L * h), ZoneOffset.UTC)
    private fun service(h: Long = 0) = AutonomousGroupChat(db, GroupStore(db, at(h)), catalog,
        resolver, responder, identity, states, settings, at(h))
    private var calls = 0
    private var during: suspend () -> Unit = {}
    private var response = "我刚整理好歌单。"
    private suspend fun lines() = db.groupDao().allLines("u", room)
    private suspend fun attempts() = db.groupDao().findRoom("u", room)!!.autoAttempts

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        room = GroupStore(db, at(-2)).create("u", "午茶", ids, GroupMode.CHAT)
        whenever(identity.requireUserId()).thenReturn("u")
        whenever(settings.isNotificationEnabled()).thenReturn(true)
        whenever(settings.isConversationMuted(any(), any())).thenReturn(false)
        whenever(settings.quietHours()).thenReturn(22 to 8)
        whenever(settings.localModelIdFlow).thenReturn(selection)
        whenever(states.load(any(), any())).thenReturn(InnerState())
        val personality = mock<PersonalityConfig> { on { interests } doReturn emptyList(); on { background } doReturn "物种：人类" }
        val preferences = mock<MemoryPreferences> { on { forgetTopics } doReturn emptyList() }
        val config = mock<CompanionConfig>()
        whenever(config.personality).thenReturn(personality)
        whenever(config.memoryPreferences).thenReturn(preferences)
        for (id in ids) {
            whenever(catalog.getCharacter(id)).thenReturn(ChatCharacter.BuiltIn(id, id, null, "伙伴"))
            whenever(resolver.resolve(id)).thenReturn(ResolvedCharacterPrompt(config))
        }
        whenever(responder.reply(any(), any(), any(), any(), any())).thenAnswer { call ->
            assertTrue(call.getArgument<GroupTurnContext>(4).spontaneous)
            flow {
                calls++
                during()
                emit(response)
            }
        }
        Unit
    }
    @After fun close() = db.close()

    @Test fun `exercise can defer the remaining speaker without spending an attempt and recovery restores initiative`() = runBlocking {
        val earlier = GroupStore(db, at(-1))
        earlier.append("u", room, ids[0], "甲", "我跑了三公里。")
        earlier.append("u", room, ids[1], "乙", "我带了张明信片。")
        store.setAutonomous("u", room, true)
        service().poll()
        assertEquals(0, calls)
        assertEquals(0, attempts())
        service(3).poll()
        assertEquals(1, calls)
        assertEquals(ids[0], lines().last().senderId)
    }

    @Test fun `opt in concurrent ticks cooldown and daily cap survive worker recreation`() = runBlocking {
        service().poll()
        assertEquals(0, calls)
        store.setAutonomous("u", room, true)
        listOf(async { service().poll() }, async { service().poll() }).awaitAll()
        assertEquals(1, calls)
        assertEquals(response, lines().single().text)
        response = "那我来挑一首。"
        service(2).poll()
        assertEquals(1, calls)
        service(3).poll()
        assertEquals(2, lines().map { it.senderId }.distinct().size)
        service(6).poll()
        assertEquals(2, calls)
        response = "今天换个风格。"
        service(24).poll()
        assertEquals(3, calls)
        assertEquals(1, attempts())
    }

    @Test fun `silence costs an attempt but is never a message and disabling revokes even after reenabling`() = runBlocking {
        store.setAutonomous("u", room, true)
        response = "[SILENT]"
        service().poll()
        assertTrue(lines().isEmpty())
        assertEquals(1, attempts())
        response = "这条已过期"
        during = { store.setAutonomous("u", room, false); store.setAutonomous("u", room, true) }
        service(3).poll()
        assertEquals(2, attempts())
        assertTrue(lines().isEmpty())
    }

    @Test fun `a real message arriving during generation wins and cannot be auto answered`() = runBlocking {
        store.setAutonomous("u", room, true)
        during = { store.append("u", room, null, "我", "我回来了") }
        service().poll()
        assertEquals("我回来了", lines().single().text)
        service(4).poll()
        assertEquals(1, calls)
    }

    @Test fun `quiet hours muted members paused contact and low energy need no model call`() = runBlocking {
        store.setAutonomous("u", room, true)
        service(8).poll()
        whenever(settings.isConversationMuted(any(), any())).thenReturn(true)
        service().poll()
        whenever(settings.isConversationMuted(any(), any())).thenReturn(false)
        whenever(states.load(any(), any())).thenReturn(InnerState(contactPaused = true))
        service().poll()
        whenever(states.load(any(), any())).thenReturn(InnerState(lastInteractionAt = at(0).millis(), energy = 0.1f))
        service().poll()
        assertEquals(0, attempts())
        assertEquals(0, calls)
    }

    @Test fun `a different account or model invalidates the stream`() = runBlocking {
        store.setAutonomous("u", room, true)
        during = { selection.value = null }
        service().poll()
        during = { whenever(identity.requireUserId()).thenReturn("other") }
        service(3).poll()
        assertEquals(2, calls)
        assertTrue(lines().isEmpty())
    }

    @Test fun `replacing members or deleting the room invalidates an in flight reply`() = runBlocking {
        store.setAutonomous("u", room, true)
        during = { store.update("u", room, "午茶", listOf("muse", "new"), GroupMode.CHAT) }
        service().poll()
        assertTrue(lines().isEmpty())
        store.update("u", room, "午茶", ids, GroupMode.CHAT)
        during = { store.delete("u", room) }
        service(3).poll()
        assertEquals(2, calls)
        assertNull(db.groupDao().findRoom("u", room))
        assertTrue(lines().isEmpty())
    }
}
