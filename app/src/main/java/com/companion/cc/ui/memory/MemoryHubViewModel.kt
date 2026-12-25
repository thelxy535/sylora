package com.companion.cc.ui.memory

import androidx.lifecycle.ViewModel
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.dao.MemoryNodeDao
import com.companion.cc.data.local.entity.MemoryNodeEntity
import com.companion.cc.data.local.entity.MemoryReviewEntity
import com.companion.cc.data.local.repository.MemoryRepository
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.memory.ReviewInboxPolicy
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

internal data class MemoryHubState(
    val userId: String,
    val characters: List<ChatCharacter>,
    val selected: ChatCharacter?,
    val count: Int? = null,
    val stars: List<MemoryNodeEntity> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MemoryHubViewModel @Inject constructor(
    characterCatalog: CharacterCatalog,
    settingsManager: SettingsManager,
    private val memoryNodeDao: MemoryNodeDao,
    private val repository: MemoryRepository,
    currentUserProvider: CurrentUserProvider
) : ViewModel() {
    internal val avatarOverrides = settingsManager.companionAvatarOverridesFlow
    private val selection = MutableStateFlow<Pair<String, String>?>(null)

    internal fun selectCharacter(userId: String, characterId: String) {
        selection.value = userId to characterId
    }

    // Never combine a new account with a cached roster, count or preview from the previous one.
    internal val state: Flow<MemoryHubState?> = currentUserProvider.userId.flatMapLatest { userId ->
        val roster = characterCatalog.observeCharacters().map { characters ->
            characters.filter { it.id.isNotBlank() && (it !is ChatCharacter.Custom || it.userId == userId) }
        }
        combine(roster, selection) { characters, choice ->
            val id = choice?.takeIf { it.first == userId }?.second
            val selected = characters.firstOrNull { it.id == id } ?: characters.firstOrNull()
            MemoryHubState(userId, characters, selected)
        }.flatMapLatest(::observeMemories).buffer(0).onStart<MemoryHubState?> { emit(null) }
    }.buffer(0)

    private fun observeMemories(hub: MemoryHubState): Flow<MemoryHubState> {
        val character = hub.selected ?: return flowOf(hub)
        val scope = MemoryScopeKey.forCharacter(hub.userId, character.id)
        return combine(
            memoryNodeDao.observeActiveCountInScope(scope),
            repository.observeNodes(scope, status = "active", limit = 12)
        ) { count, nodes ->
            val stars = if (count == 0) emptyList() else memoryStars(nodes, scope, System.currentTimeMillis())
            hub.copy(count = count, stars = stars)
        }.onStart { emit(hub) }
    }
}

/** Repository order is most recently updated first. Never preview hidden or out-of-scope rows. */
internal fun memoryStars(nodes: List<MemoryNodeEntity>, scope: String, now: Long): List<MemoryNodeEntity> =
    nodes.asSequence().filter { node ->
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
