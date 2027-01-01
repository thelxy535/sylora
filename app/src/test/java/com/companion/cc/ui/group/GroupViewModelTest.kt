package com.companion.cc.ui.group

import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.group.*
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class GroupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val owner = MutableStateFlow("one")
    private val backend = MutableStateFlow<String?>("local")
    private val log = MutableStateFlow<List<GroupLine>>(emptyList())
    private val room = GroupRoom("r", "夜谈", listOf("a", "b"), GroupMode.CHAT, 0L)
    private val rooms = MutableStateFlow(listOf(room))
    private val members = room.memberIds.map { ChatCharacter.BuiltIn(it, it.uppercase(), null, "") }
    private val responder = mock<GroupResponder>()
    private lateinit var store: GroupStore
    private lateinit var vm: GroupViewModel

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        val users = mock<CurrentUserProvider> {
            on { userId } doReturn owner
            onBlocking { requireUserId() } doAnswer { owner.value }
        }
        store = mock<GroupStore> {
            on { rooms("one") } doReturn this@GroupViewModelTest.rooms
            on { rooms("two") } doReturn flowOf(emptyList())
            on { lines(eq("one"), any(), any()) } doReturn log
            onBlocking { append(eq("one"), eq("r"), anyOrNull(), any(), any()) } doAnswer {
                val row = GroupLine(log.value.size.toString(), it.getArgument(2), it.getArgument(3), it.getArgument(4), 0L)
                log.value += row
                row
            }
            onBlocking { appendReply(eq("one"), eq("r"), any(), any(), any(), any()) } doAnswer {
                log.value += GroupLine(log.value.size.toString(), it.getArgument(2), it.getArgument(3), it.getArgument(4), 0L)
            }
            onBlocking { context(eq("one"), eq("r"), any(), eq(members.associate { it.id to it.name })) } doAnswer {
                GroupTurnContext(log.value)
            }
        }
        val catalog = mock<CharacterCatalog> { on { observeCharacters() } doReturn flowOf(members) }
        val settings = mock<SettingsManager> { on { localModelIdFlow } doReturn backend }
        whenever(responder.speakers(eq(room), eq(members), any(), isNull())).thenReturn(members)
        vm = GroupViewModel(users, store, catalog, responder, settings)
        dispatcher.scheduler.runCurrent()
        vm.select(room.id)
        dispatcher.scheduler.runCurrent()
        vm.draft("去露营吗")
    }

    @Test fun `drafts return only to their room and lose a departed addressee and previous account`() = runTest(dispatcher) {
        val other = room.copy(id = "other")
        rooms.value = listOf(room, other)
        runCurrent()
        vm.target("b")
        vm.select(other.id)
        assertTrue(vm.ui.value.draft.isEmpty())
        vm.draft("另一群的消息")
        vm.select(room.id)
        assertEquals("去露营吗", vm.ui.value.draft)
        assertEquals("b", vm.ui.value.target)
        vm.select(other.id)
        assertEquals("另一群的消息", vm.ui.value.draft)
        rooms.value = listOf(room.copy(memberIds = listOf("a", "c")), other)
        runCurrent()
        vm.select(room.id)
        assertNull(vm.ui.value.target)
        assertEquals("去露营吗", vm.ui.value.draft)
        assertNotNull(vm.ui.value.error)
        vm.select(null)
        owner.value = "two"
        runCurrent()
        owner.value = "one"
        runCurrent()
        vm.select(room.id)
        assertTrue(vm.ui.value.draft.isEmpty())
    }

    @After fun close() {
        vm.stop()
        Dispatchers.resetMain()
    }

    @Test fun `autonomy is scoped to the edited room and follows stored changes, not taps`() = runTest(dispatcher) {
        rooms.value = listOf(room, room.copy(id = "other"))
        runCurrent()
        vm.edit(true)
        assertFalse(vm.ui.value.room!!.autonomous)
        vm.setAutonomous("one", "r", true)
        vm.setAutonomous("one", "r", true)
        assertTrue(vm.ui.value.saving)
        runCurrent()
        verify(store).setAutonomous("one", "r", true)
        assertFalse(vm.ui.value.room!!.autonomous)
        rooms.value = rooms.value.map { it.copy(autonomous = it.id == "r") }
        runCurrent()
        assertTrue(vm.ui.value.room!!.autonomous)
        assertTrue(vm.ui.value.editing)
        assertEquals("去露营吗", vm.ui.value.draft)
        vm.setAutonomous("one", "r", true) // Already enabled.
        vm.setAutonomous("one", "r", false)
        runCurrent()
        verify(store).setAutonomous("one", "r", false)
        verify(store, times(2)).setAutonomous(any(), any(), any())
    }

    @Test fun `a stale confirmation cannot follow an editor, account or room switch`() = runTest(dispatcher) {
        rooms.value = listOf(room, room.copy(id = "other"), room.copy(id = "story", mode = GroupMode.STORY),
            room.copy(id = "play", mode = GroupMode.ROLEPLAY))
        runCurrent()
        vm.edit(true)
        vm.edit(false)
        vm.setAutonomous("one", "r", true)
        runCurrent()
        vm.select("other")
        vm.edit(true)
        vm.setAutonomous("one", "r", true)
        runCurrent()
        for (id in listOf("story", "play")) {
            vm.select(id)
            vm.edit(true)
            vm.setAutonomous("one", id, true)
            runCurrent()
        }
        vm.select("r")
        vm.edit(true)
        vm.setAutonomous("two", "r", true)
        runCurrent()
        vm.setAutonomous("one", "r", true)
        owner.value = "two"
        advanceUntilIdle()
        verify(store, never()).setAutonomous(any(), any(), any())
        assertEquals("two", vm.ui.value.owner)
        assertFalse(vm.ui.value.saving || vm.ui.value.editing)
        assertNull(vm.ui.value.room)
    }

    @Test fun `queued changes do not follow a room switch or a round trip`() = runTest(dispatcher) {
        rooms.value = listOf(room, room.copy(id = "other"))
        runCurrent()
        vm.edit(true)
        vm.delete()
        vm.select("other")
        runCurrent()
        vm.edit(true)
        vm.save("新名字", room.memberIds, GroupMode.CHAT)
        vm.select("r")
        runCurrent()
        vm.remember(GroupLine("note", "a", "A", "周末去阅览室", 1L))
        vm.select("other")
        vm.select("r")
        advanceUntilIdle()
        verify(store, never()).delete(any(), any())
        verify(store, never()).update(any(), any(), any(), any(), any())
        verify(store, never()).remember(any(), any(), any(), any())
        assertFalse(vm.ui.value.saving)
        assertEquals("r", vm.ui.value.selected)
    }

    @Test fun `an already started deletion does not close the newly opened room`() = runTest(dispatcher) {
        rooms.value = listOf(room, room.copy(id = "other"))
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        whenever(store.delete("one", "r")).doSuspendableAnswer { gate.await() }
        vm.edit(true)
        vm.delete()
        runCurrent()
        verify(store).delete("one", "r")
        vm.select("other")
        vm.draft("另一群的草稿")
        gate.complete(Unit)
        advanceUntilIdle()
        verify(store, never()).delete("one", "other")
        assertEquals("other", vm.ui.value.selected)
        assertEquals("另一群的草稿", vm.ui.value.draft)
        assertFalse(vm.ui.value.saving)
    }

    @Test fun `failed disable keeps the switch on and allows another try`() = runTest(dispatcher) {
        rooms.value = listOf(room.copy(autonomous = true))
        runCurrent()
        whenever(store.setAutonomous("one", "r", false)).thenThrow(IllegalStateException()).thenReturn(Unit)
        vm.edit(true)
        vm.setAutonomous("one", "r", false)
        runCurrent()
        assertTrue(vm.ui.value.room!!.autonomous)
        assertFalse(vm.ui.value.saving)
        assertNotNull(vm.ui.value.error)
        vm.setAutonomous("one", "r", false)
        runCurrent()
        rooms.value = listOf(room)
        runCurrent()
        assertFalse(vm.ui.value.room!!.autonomous)
        assertNull(vm.ui.value.error)
        verify(store, times(2)).setAutonomous("one", "r", false)
    }

    @Test fun `second speaker sees the committed first reply and duplicate taps are ignored`() = runTest(dispatcher) {
        whenever(responder.reply(any(), any(), any(), any(), any())).thenReturn(flowOf("周六", "吧"), flowOf("好啊"))
        vm.send()
        vm.send()
        advanceUntilIdle()
        val messages = vm.ui.value.lines
        assertEquals(listOf(null, "a", "b"), messages.map { it.senderId })
        assertEquals(listOf("去露营吗", "周六吧", "好啊"), messages.map { it.text })
        verify(responder).reply("one", room, members, members[1], GroupTurnContext(messages.take(2)))
        assertFalse(vm.ui.value.generating)
    }

    @Test fun `stop discards only partial reply and continue does not repeat user message`() = runTest(dispatcher) {
        whenever(responder.reply(any(), any(), any(), any(), any())).thenReturn(
            flow { emit("半句"); awaitCancellation() }, flowOf("完整"), flowOf("同意"))
        vm.send()
        runCurrent()
        assertEquals("半句", vm.ui.value.partial)
        vm.stop()
        runCurrent()
        assertEquals("去露营吗", log.value.single().text)
        assertTrue(vm.ui.value.partial.isEmpty())
        vm.send(continueOnly = true)
        advanceUntilIdle()
        assertEquals(listOf("去露营吗", "完整", "同意"), log.value.map { it.text })
    }

    @Test fun `changing backend halts the round and switching owner clears all room state`() = runTest(dispatcher) {
        whenever(responder.reply(any(), any(), any(), any(), any())).thenReturn(flow { emit("思考中"); awaitCancellation() })
        vm.send()
        runCurrent()
        backend.value = null
        runCurrent()
        assertFalse(vm.ui.value.generating)
        assertEquals(1, log.value.size)
        vm.draft("本地草稿")
        vm.target("a")
        owner.value = "two"
        advanceUntilIdle()
        val next = vm.ui.value
        assertEquals("two", next.owner)
        assertNull(next.selected)
        assertNull(next.target)
        assertTrue(next.draft.isEmpty() && next.lines.isEmpty() && next.rooms.isEmpty())
    }

    @Test fun `failure after posting lets a directed turn resume without replaying the user`() = runTest(dispatcher) {
        whenever(responder.speakers(eq(room), eq(members), any(), eq("b"))).thenReturn(listOf(members.last()))
        whenever(responder.reply(any(), any(), any(), any(), any())).thenReturn(flow { error("offline") }, flowOf("行"))
        vm.target("b")
        vm.send()
        runCurrent()
        assertNotNull(vm.ui.value.error)
        assertEquals("@B 去露营吗", log.value.single().text)
        vm.target("b")
        vm.send(continueOnly = true)
        advanceUntilIdle()
        assertEquals(listOf(null, "b"), log.value.map { it.senderId })
        assertNull(vm.ui.value.error)
    }
}
