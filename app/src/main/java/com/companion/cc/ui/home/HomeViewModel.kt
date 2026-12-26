package com.companion.cc.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CompanionLifeService
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.OnlineStatusManager
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.MessageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDateTime
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Content(val userId: String, val items: List<HomeCharacterItem>) : HomeUiState
    data class Failure(val message: String) : HomeUiState
}

data class HomeCharacterItem(
    val character: ChatCharacter,
    val lastMessage: Message?,
    val isOnline: Boolean,
    val hasUnreadMessage: Boolean = false,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val readAt: Long = 0
)

internal fun List<HomeCharacterItem>.homeSearchResults(query: String?): List<HomeCharacterItem> {
    val term = query?.trim().orEmpty()
    if (term.isEmpty()) return this
    return filter { item ->
        item.character.name.contains(term, ignoreCase = true) ||
            (!item.hasUnreadMessage && item.lastMessage?.content?.contains(term, ignoreCase = true) == true)
    }
}

internal fun hasUnreadAssistantMessage(message: Message?, readAt: Long): Boolean =
    message?.role == MessageRole.ASSISTANT && message.timestamp > readAt

internal data class MessageMatch(val character: ChatCharacter, val message: Message)

internal fun HomeUiState.Content.visibleMatches(matches: List<Message>): List<MessageMatch> {
    val byId = items.associateBy { it.character.id }
    return matches.mapNotNull { message ->
        val row = byId[message.companionId] ?: return@mapNotNull null
        if (message.userId != userId || hasUnreadAssistantMessage(message, row.readAt)) null
        else MessageMatch(row.character, message)
    }
}

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel @Inject constructor(
    private val messageRepository: MessageRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val onlineStatusManager: OnlineStatusManager,
    private val characterCatalog: CharacterCatalog,
    private val settingsManager: SettingsManager,
    private val life: CompanionLifeService
) : ViewModel() {
    internal fun markConversationRead(userId: String, companionId: String) {
        val state = uiState.value as? HomeUiState.Content ?: return
        if (state.userId != userId) return
        val last = state.items.firstOrNull { it.character.id == companionId }?.lastMessage ?: return
        viewModelScope.launch {
            if (currentUserProvider.requireUserId() == userId) {
                settingsManager.saveConversationReadAt(userId, companionId, last.timestamp)
            }
        }
    }

    internal fun update(userId: String, character: String, pinned: Boolean? = null, muted: Boolean? = null) {
        viewModelScope.launch {
            if (currentUserProvider.requireUserId() == userId) {
                settingsManager.updateConversation(userId, character, pinned, muted)
            }
        }
    }

    internal suspend fun search(state: HomeUiState.Content, query: String): List<MessageMatch> {
        if (query.isBlank()) return emptyList()
        val matches = messageRepository.searchMessagesOnce(state.userId, null, query.trim(), limit = 40)
        return if (currentUserProvider.requireUserId() == state.userId) state.visibleMatches(matches) else emptyList()
    }

    internal suspend fun today(userId: String, characterId: String, now: LocalDateTime) = withContext(Dispatchers.IO) {
        life.summary(userId, characterId, now)
    }

    val uiState: StateFlow<HomeUiState> = currentUserProvider.userId.flatMapLatest { userId ->
        characterCatalog.observeCharacters().flatMapLatest catalogScope@{ catalog ->
            val characters = catalog.filter { it !is ChatCharacter.Custom || it.userId == userId }
            if (characters.isEmpty()) return@catalogScope flowOf(HomeUiState.Content(userId, emptyList()))
            val rows = combine(characters.map { character ->
                combine(
                    messageRepository.observeLatestMessage(userId, character.id),
                    settingsManager.conversationPreferences(userId, character.id)
                ) { message, prefs ->
                    HomeCharacterItem(character, message, false, hasUnreadAssistantMessage(message, prefs.readAt),
                        prefs.pinned, prefs.muted, prefs.readAt)
                }
            }) { items -> items.sortedWith(compareByDescending<HomeCharacterItem> { it.pinned }
                .thenByDescending { it.lastMessage?.timestamp ?: Long.MIN_VALUE }) }
            // Presence changes must not tear down all Room/DataStore subscriptions.
            combine(rows, onlineStatusManager.onlineCompanions) { items, online ->
                val recent = System.currentTimeMillis() - 5 * 60 * 1000L
                HomeUiState.Content(userId, items.map {
                    it.copy(isOnline = it.character.id in online || it.character.isBuiltIn() ||
                        (it.lastMessage?.timestamp ?: 0) > recent)
                })
            }
        }.map<HomeUiState.Content, HomeUiState> { it }
            .onStart { emit(HomeUiState.Loading) }
            .catch { emit(HomeUiState.Failure("消息加载失败，请重新打开消息页。")) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), HomeUiState.Loading)

    internal val isLocalModel = settingsManager.localModelIdFlow.map { it != null }.distinctUntilChanged()
    val avatarOverrides = settingsManager.companionAvatarOverridesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
}
