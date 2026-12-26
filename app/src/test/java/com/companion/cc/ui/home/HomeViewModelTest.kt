package com.companion.cc.ui.home

import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.ConversationPreferences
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
        whenever(settings.conversationPreferences("user-real", "muse")).thenReturn(flowOf(ConversationPreferences(0)))
        whenever(settings.conversationPreferences("user-real", "custom-1")).thenReturn(flowOf(ConversationPreferences(0)))
        val vm = HomeViewModel(messages, users, onlineStatus, catalog, settings, mock())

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
        whenever(settings.conversationPreferences("user-real", "muse")).thenReturn(flowOf(ConversationPreferences(0)))
        whenever(settings.conversationPreferences("user-real", "custom-1")).thenReturn(flowOf(ConversationPreferences(0)))
        val vm = HomeViewModel(messages, users, onlineStatus, catalog, settings, mock())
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

    @Test fun `pinning outlasts new replies and switching account clears old rows`() = runTest(main.dispatcher) {
        val catalog = mock<CharacterCatalog>()
        val users = mock<CurrentUserProvider>()
        val messages = mock<MessageRepository>()
        val online = mock<OnlineStatusManager>()
        val settings = mock<com.companion.cc.data.local.SettingsManager>()
        val user = MutableStateFlow("user-real")
        val pin = MutableStateFlow(ConversationPreferences(0, pinned = true, muted = true))
        whenever(users.userId).thenReturn(user)
        whenever(online.onlineCompanions).thenReturn(MutableStateFlow(emptySet()))
        whenever(catalog.observeCharacters()).thenReturn(flowOf(listOf(TestCharacters.customChat("one"), TestCharacters.muse())))
        whenever(settings.companionAvatarOverridesFlow).thenReturn(flowOf(emptyMap()))
        whenever(settings.localModelIdFlow).thenReturn(flowOf(null))
        whenever(settings.conversationPreferences("user-real", "muse")).thenReturn(pin)
        whenever(settings.conversationPreferences("user-real", "one")).thenReturn(flowOf(ConversationPreferences(0)))
        whenever(settings.conversationPreferences("other", "muse")).thenReturn(flowOf(ConversationPreferences(0)))
        whenever(messages.observeLatestMessage("user-real", "one")).thenReturn(flowOf(TestMessages.message("one", 30)))
        whenever(messages.observeLatestMessage("user-real", "muse")).thenReturn(flowOf(TestMessages.message("muse", 10)))
        whenever(messages.observeLatestMessage("other", "muse")).thenReturn(flowOf(null))
        val vm = HomeViewModel(messages, users, online, catalog, settings, mock())
        val job = vm.uiState.launchIn(this)
        fun items() = (vm.uiState.value as HomeUiState.Content).items
        advanceUntilIdle()
        assertEquals("muse", items().first().character.id)
        assertEquals(true, items().first().muted)
        pin.value = ConversationPreferences(0)
        advanceUntilIdle()
        assertEquals("one", items().first().character.id)
        user.value = "other"
        advanceUntilIdle()
        assertEquals("muse", items().single().character.id)
        assertEquals(null, items().single().lastMessage)
        job.cancel()
    }
    @Test fun `history matches exclude unread foreign and removed character rows`() {
        val muse = HomeCharacterItem(TestCharacters.muse(), null, true, readAt = 10)
        val visible = TestMessages.message("muse", 9L)
        val result = HomeUiState.Content("user-real", listOf(muse)).visibleMatches(listOf(
            visible, visible.copy(timestamp = 20), visible.copy(userId = "other"), visible.copy(companionId = "deleted")
        ))
        assertEquals(listOf(MessageMatch(muse.character, visible)), result)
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
