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
    private val members = room.memberIds.map { ChatCharacter.BuiltIn(it, it.uppercase(), null, "") }
    private val responder = mock<GroupResponder>()
    private lateinit var vm: GroupViewModel

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        val users = mock<CurrentUserProvider> {
            on { userId } doReturn owner
            onBlocking { requireUserId() } doAnswer { owner.value }
        }
        val store = mock<GroupStore> {
            on { rooms("one") } doReturn flowOf(listOf(room))
            on { rooms("two") } doReturn flowOf(emptyList())
            on { lines(eq("one"), eq("r"), any()) } doReturn log
            onBlocking { append(eq("one"), eq("r"), anyOrNull(), any(), any()) } doAnswer {
                val row = GroupLine(log.value.size.toString(), it.getArgument(2), it.getArgument(3), it.getArgument(4), 0L)
                log.value += row
                row
            }
            onBlocking { appendReply(eq("one"), eq("r"), any(), any(), any(), any()) } doAnswer {
                log.value += GroupLine(log.value.size.toString(), it.getArgument(2), it.getArgument(3), it.getArgument(4), 0L)
            }
            onBlocking { context(eq("one"), eq("r"), any()) } doAnswer { GroupTurnContext(log.value) }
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

    @After fun close() {
        vm.stop()
        Dispatchers.resetMain()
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
