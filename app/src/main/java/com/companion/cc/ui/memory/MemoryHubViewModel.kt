package com.companion.cc.ui.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.repository.MemoryStoryQuery
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CompanionLifeService
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.MemoryStory
import com.companion.cc.domain.memory.ReviewInboxPolicy
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

internal data class MemoryHubState(
    val userId: String,
    val characters: List<ChatCharacter>,
    val selected: ChatCharacter?,
    val count: Int? = null,
    val stars: List<MemoryNodeEntity> = emptyList(),
    val story: MemoryStory? = null,
    val failed: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MemoryHubViewModel @Inject constructor(
    characterCatalog: CharacterCatalog,
    settingsManager: SettingsManager,
    private val stories: MemoryStoryQuery,
    private val life: CompanionLifeService,
    currentUserProvider: CurrentUserProvider
) : ViewModel() {
    internal val avatarOverrides = settingsManager.companionAvatarOverridesFlow
    private val selection = MutableStateFlow<Pair<String, String>?>(null)
    private val reload = MutableStateFlow(0)

    internal fun retry() { reload.value++ }

    internal suspend fun characterLife(userId: String, characterId: String) = withContext(Dispatchers.IO) {
        life.summary(userId, characterId)
    }

    internal fun selectCharacter(userId: String, characterId: String) {
        selection.value = userId to characterId
    }

    // Never combine a new account with a cached roster, count or preview from the previous one.
    internal val state = currentUserProvider.userId.flatMapLatest { userId ->
        val roster = characterCatalog.observeCharacters().map { characters ->
            characters.filter { it.id.isNotBlank() && (it !is ChatCharacter.Custom || it.userId == userId) }
        }
        combine(roster, selection, reload) { characters, choice, _ ->
            val id = choice?.takeIf { it.first == userId }?.second
            val selected = characters.firstOrNull { it.id == id } ?: characters.firstOrNull()
            MemoryHubState(userId, characters, selected)
        }.flatMapLatest(::observeMemories).buffer(0).onStart<MemoryHubState?> { emit(null) }
    }.buffer(0).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)

    private fun observeMemories(hub: MemoryHubState): Flow<MemoryHubState> {
        val character = hub.selected ?: return flowOf(hub)
        val scope = MemoryScopeKey.forCharacter(hub.userId, character.id)
        return stories.observe(hub.userId, character.id).map { story ->
            val stars = memoryStars(story.memories.asSequence().map { it.node }, scope, System.currentTimeMillis())
            hub.copy(count = story.activeCount, stars = stars, story = story)
        }.onStart { emit(hub) }.catch { emit(hub.copy(failed = true)) }
    }
}

/** Story order is most recently updated first. Never preview sensitive or out-of-scope rows. */
internal fun memoryStars(nodes: Sequence<MemoryNodeEntity>, scope: String, now: Long): List<MemoryNodeEntity> =
    nodes.filter { node ->
        node.scopeKey == scope && node.status == "active" && node.validFrom <= now &&
            (node.validUntil ?: Long.MAX_VALUE) > now &&
            (node.title.isNotBlank() || node.content.isNotBlank()) && !node.isSensitivePreview()
    }.take(3).toList()

// The inbox policy accepts reviews only; apply its same restrictions after confirmation.
private fun MemoryNodeEntity.isSensitivePreview() = ReviewInboxPolicy.isSensitive(
    MemoryReviewEntity(
        id = id, scopeKey = scopeKey, kind = kind, title = title, content = content,
        confidence = confidence, status = status, proposalHash = "", createdAt = createdAt
    )
)
