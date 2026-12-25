package com.companion.cc.ui.companion

import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CompanionLifeService
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionDetailViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val catalog = mock<CharacterCatalog>()
    private val repository = mock<MessageRepository>()
    private val settings = mock<SettingsManager>()
    private val custom = mock<CustomCharacterRepository>()
    private val service = mock<CompanionLifeService>()
    private val users = object : CurrentUserProvider {
        override val userId = MutableStateFlow("user-1")
        override suspend fun requireUserId() = userId.value
    }
    private val viewModel = CompanionDetailViewModel(catalog, users, repository, settings, custom, service)
    private val content = viewModel.uiState.filterIsInstance<CompanionDetailUiState.Content>()

    private suspend fun setup(character: ChatCharacter, messages: List<Message> = emptyList()) {
        whenever(catalog.getCharacter(character.id)).thenReturn(character)
        whenever(repository.getMessages(eq("user-1"), eq(character.id), any(), eq(0))).thenReturn(flowOf(messages))
        whenever(settings.getCompanionAvatarFlow(character.id)).thenReturn(flowOf("content://avatar"))
    }

    @Test fun requestedCharacterUsesCurrentUserAndExactMessageScope() = runTest(main.dispatcher) {
        val character = ChatCharacter.BuiltIn("muse", "缪斯", null, "生活背景")
        setup(character, listOf(Message(id = "one", userId = "user-1", companionId = "muse",
            role = MessageRole.USER, content = "hello", timestamp = 1)))
        viewModel.setCompanion("muse")
        val state = content.first()
        verify(repository).getMessages("user-1", "muse", 500, 0)
        assertEquals(character, state.character)
        assertEquals("content://avatar", state.avatar)
        assertEquals(1, state.messageCount)
        assertEquals(1L, state.firstMetTimestamp)
        assertNotEquals(state.introduction, state.background)
        assertNull(state.voiceConfig)
    }

    @Test fun unknownCharacterEmitsMissingWithoutReadingMessages() = runTest(main.dispatcher) {
        viewModel.setCompanion("deleted-character")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value is CompanionDetailUiState.Missing)
        verifyNoInteractions(repository, service)
    }

    @Test fun saveAvatarTargetsTheSelectedCharacter() = runTest(main.dispatcher) {
        setup(ChatCharacter.BuiltIn("muse", "缪斯", null, "背景"))
        viewModel.setCompanion("muse")
        content.first()
        viewModel.saveAvatar("content://new-avatar")
        advanceUntilIdle()
        verify(settings).saveCompanionAvatar("user-1", "muse", "content://new-avatar")
    }

    @Test fun resumeRefreshesFictionWithoutInventingHistoryAndAccountChangeDropsCustomProfile() = runTest(main.dispatcher) {
        val character = ChatCharacter.Custom("friend", "林", null, "介绍", "", "user-1")
        val voice = VoiceConfig(speed = .8f)
        setup(character)
        whenever(custom.getCharacterByIdForUser("friend", "user-1")).thenReturn(
            CustomCharacter("friend", "user-1", "林", null, "介绍", PersonalityTraits.default(), "背景", "你好",
                emptyList(), voice, null))
        val morning = CompanionLifeSummary("起床", "日记", "读书", "看书", "写书", "开心", "初识", false)
        val night = morning.copy(activity = "睡觉", resting = true)
        whenever(service.summary(eq("user-1"), eq("friend"), any())).thenReturn(morning, night)
        viewModel.setCompanion("friend")
        val first = content.first()
        assertEquals("背景", first.background)
        assertEquals(voice, first.voiceConfig)
        assertEquals(morning, first.life)
        assertNull(first.firstMetTimestamp)
        viewModel.setCompanion("friend")
        assertEquals(0, content.first { it.life == night }.messageCount)
        users.userId.value = "user-2"
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value is CompanionDetailUiState.Missing)
        verify(repository, never()).getMessages(eq("user-2"), any(), any(), any())
    }
}
