package com.companion.cc.ui.story

import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.story.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class StoryWorldViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val owner = MutableStateFlow("one")
    private val saved = MutableStateFlow(listOf(storyFixture()))
    private val router = mock<TextGenerationRouter>()
    private lateinit var vm: StoryWorldViewModel
    private val reply = """[{"speaker":"r1","text":"等潮水退了就走。"}]"""

    @Before fun setup() {
        val users = mock<CurrentUserProvider> {
            on { userId } doReturn owner
            onBlocking { requireUserId() } doAnswer { owner.value }
        }
        val catalog = mock<CharacterCatalog> { on { observeCharacters() } doReturn flowOf(emptyList()) }
        val settings = mock<SettingsManager> { on { localModelIdFlow } doReturn flowOf("local") }
        val store = mock<StoryWorldStore> {
            on { observe("one") } doReturn saved
            on { observe("two") } doReturn flowOf(emptyList())
            onBlocking { update(eq("one"), eq("world"), any()) } doAnswer { call ->
                val transform = call.getArgument<(StoryWorld) -> StoryWorld>(2)
                transform(saved.value.single()).also { saved.value = listOf(it) }
            }
        }
        vm = StoryWorldViewModel(users, store, router, catalog, settings)
        main.dispatcher.scheduler.runCurrent()
        vm.openWorld("world")
    }

    @After fun close() { vm.viewModelScope.cancel() }

    @Test fun `rejected player dialogue keeps the action and edited retry preserves its addressee through rewind`() = runTest(main.dispatcher) {
        whenever(router.complete(any(), any())).thenReturn("""[{"speaker":"r2","text":"代写"}]""", reply)
        val host = vm.stageHost()
        host.submit(StoryIntent.SPEAK, "去哪里", "guide")
        host.submit(StoryIntent.SPEAK, "重复", "guide")
        runCurrent()
        val original = requireNotNull(vm.ui.value.world?.pending)
        assertEquals("去哪里", original.text)
        assertNotNull(vm.ui.value.error)
        assertTrue(saved.value.single().turns.isEmpty())
        host.reviseAndRetry("什么时候走？")
        runCurrent()
        val result = saved.value.single()
        assertNull(result.pending)
        val action = result.turns.single().action
        assertNotEquals(original.id, action.id)
        assertEquals(original.copy(id = action.id, text = "什么时候走？"), action)
        host.switchRole("guide")
        runCurrent()
        host.rewindBefore(action.id)
        runCurrent()
        assertEquals("guest", saved.value.single().playerId)
        assertEquals(action, vm.ui.value.draftAction)
        verify(router, times(2)).complete(any(), any())
    }

    @Test fun `empty observation is saved before generation and stop then retry commits exactly once`() = runTest(main.dispatcher) {
        whenever(router.complete(any(), any())).doSuspendableAnswer { awaitCancellation() }
        assertFalse(vm.submit(StoryIntent.SPEAK, " ", null))
        assertTrue(vm.submit(StoryIntent.PASS, "", null))
        runCurrent()
        val pending = requireNotNull(saved.value.single().pending)
        assertEquals(StoryIntent.PASS, pending.intent)
        assertTrue(pending.text.isNotBlank())
        vm.stop()
        runCurrent()
        assertFalse(vm.ui.value.busy)
        assertEquals(pending, vm.ui.value.world?.pending)
        doReturn(reply).whenever(router).complete(any(), any())
        vm.retry()
        runCurrent()
        assertEquals(pending, saved.value.single().turns.single().action)
        assertNull(saved.value.single().pending)
    }

    @Test fun `changing owner while waiting cannot leak the draft or complete the previous story`() = runTest(main.dispatcher) {
        whenever(router.complete(any(), any())).doSuspendableAnswer { awaitCancellation() }
        vm.submit(StoryIntent.THINK, "旧账号的草稿")
        runCurrent()
        owner.value = "two"
        runCurrent()
        assertNull(vm.ui.value.world)
        assertNull(vm.ui.value.draftAction)
        assertTrue(vm.ui.value.worlds.isEmpty())
        assertFalse(vm.ui.value.busy)
        assertEquals("旧账号的草稿", saved.value.single().pending?.text)
    }
}
