package com.companion.cc.ui.home

import com.companion.cc.MainDispatcherRule
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.OnlineStatusManager
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `home emits built in and custom rows sorted by latest message`() = runTest(main.dispatcher) {
        val catalog = mock<CharacterCatalog>()
        val users = mock<CurrentUserProvider>()
        val messages = mock<MessageRepository>()
        val onlineStatus = mock<OnlineStatusManager>()

        whenever(users.userId).thenReturn(flowOf("user-real"))
        whenever(onlineStatus.onlineCompanions).thenReturn(MutableStateFlow(emptySet()))
        whenever(catalog.observeCharacters()).thenReturn(
            flowOf(
                listOf(
                    TestCharacters.customChat("custom-1"),
                    TestCharacters.muse()
                )
            )
        )
        whenever(messages.observeLatestMessage("user-real", "muse"))
            .thenReturn(flowOf(TestMessages.message("muse", timestamp = 10L)))
        whenever(messages.observeLatestMessage("user-real", "custom-1"))
            .thenReturn(flowOf(TestMessages.message("custom-1", timestamp = 20L)))

        val settings = mock<com.companion.cc.data.local.SettingsManager>()
        whenever(settings.companionAvatarOverridesFlow).thenReturn(flowOf(emptyMap()))
        whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
        whenever(settings.conversationReadAtFlow("user-real", "muse")).thenReturn(flowOf(0L))
        whenever(settings.conversationReadAtFlow("user-real", "custom-1")).thenReturn(flowOf(0L))
        val vm = HomeViewModel(messages, users, onlineStatus, catalog, settings)

        val job = vm.uiState.launchIn(this)
        advanceUntilIdle()
        job.cancel()

        val state = vm.uiState.value
        assert(state is HomeUiState.Content) { "Expected Content but got ${state::class.simpleName}" }
        val items = (state as HomeUiState.Content).items
        assertEquals(listOf("custom-1", "muse"), items.map { it.character.id })
    }

    @Test
    fun `home moves a character to the top when its latest message changes`() = runTest(main.dispatcher) {
        val catalog = mock<CharacterCatalog>()
        val users = mock<CurrentUserProvider>()
        val messages = mock<MessageRepository>()
        val onlineStatus = mock<OnlineStatusManager>()
        val museMessages = MutableStateFlow<Message?>(null)
        val customMessages = MutableStateFlow<Message?>(TestMessages.message("custom-1", timestamp = 20L))

        whenever(users.userId).thenReturn(flowOf("user-real"))
        whenever(onlineStatus.onlineCompanions).thenReturn(MutableStateFlow(emptySet()))
        whenever(catalog.observeCharacters()).thenReturn(
            flowOf(listOf(TestCharacters.muse(), TestCharacters.customChat("custom-1")))
        )
        whenever(messages.observeLatestMessage("user-real", "muse")).thenReturn(museMessages)
        whenever(messages.observeLatestMessage("user-real", "custom-1")).thenReturn(customMessages)

        val settings = mock<com.companion.cc.data.local.SettingsManager>()
        whenever(settings.companionAvatarOverridesFlow).thenReturn(flowOf(emptyMap()))
        whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
        whenever(settings.conversationReadAtFlow("user-real", "muse")).thenReturn(flowOf(0L))
        whenever(settings.conversationReadAtFlow("user-real", "custom-1")).thenReturn(flowOf(0L))
        val vm = HomeViewModel(messages, users, onlineStatus, catalog, settings)
        val job = vm.uiState.launchIn(this)
        advanceUntilIdle()

        assertEquals(
            listOf("custom-1", "muse"),
            (vm.uiState.value as HomeUiState.Content).items.map { it.character.id }
        )

        museMessages.value = TestMessages.message("muse", timestamp = 30L)
        advanceUntilIdle()

        assertEquals(
            listOf("muse", "custom-1"),
            (vm.uiState.value as HomeUiState.Content).items.map { it.character.id }
        )
        job.cancel()
    }

    @Test
    fun `search preserves recency matches names and does not expose unread text`() {
        val custom = HomeCharacterItem(TestCharacters.customChat("1"), TestMessages.message("1", 20L), false, true)
        val muse = HomeCharacterItem(TestCharacters.muse(), TestMessages.message("muse", 10L), true)
        val rows = listOf(custom, muse)
        assertEquals(rows, rows.homeSearchResults("  "))
        assertEquals(listOf(custom), rows.homeSearchResults(" CUSTOM "))
        assertEquals(listOf(muse), rows.homeSearchResults("message"))
        assertEquals(emptyList<HomeCharacterItem>(), rows.homeSearchResults("unknown"))
    }

    @Test
    fun `recent message labels distinguish midnight and previous years`() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.of(2026, 1, 1)
        fun label(instant: String) = formatTimestamp(java.time.Instant.parse(instant).toEpochMilli(), zone, today)
        assertEquals("00:00", label("2025-12-31T16:00:00Z"))
        assertEquals("昨天", label("2025-12-31T15:59:00Z"))
        assertEquals("12/31", label("2024-12-31T15:59:00Z"))
    }

    object TestCharacters {
        fun muse() = ChatCharacter.BuiltIn(
            id = "muse",
            name = "Muse",
            avatar = "🎨",
            description = "Creative companion"
        )

        fun customChat(id: String) = ChatCharacter.Custom(
            id = id,
            name = "Custom $id",
            avatar = null,
            description = "Test character",
            personality = "friendly, helpful",
            userId = "user-real"
        )
    }

    object TestMessages {
        fun message(companionId: String, timestamp: Long) = Message(
            id = "msg-$companionId",
            userId = "user-real",
            companionId = companionId,
            role = MessageRole.ASSISTANT,
            content = "Test message",
            timestamp = timestamp
        )
    }
}
