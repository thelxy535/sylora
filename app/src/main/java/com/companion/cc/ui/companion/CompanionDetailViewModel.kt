package com.companion.cc.ui.companion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.character.CompanionLifeService
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.VoiceConfig
import com.companion.cc.domain.model.companions
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface CompanionDetailUiState {
    data object Loading : CompanionDetailUiState
    data object Missing : CompanionDetailUiState
    data class Content(
        val userId: String,
        val character: ChatCharacter,
        val introduction: String,
        val background: String,
        val voiceConfig: VoiceConfig?,
        val life: CompanionLifeSummary?,
        val avatar: String?,
        val messageCount: Int,
        val firstMetTimestamp: Long?
    ) : CompanionDetailUiState

    data class Failure(val message: String) : CompanionDetailUiState
}

@HiltViewModel
class CompanionDetailViewModel @Inject constructor(
    private val characterCatalog: CharacterCatalog,
    private val currentUserProvider: CurrentUserProvider,
    private val messageRepository: MessageRepository,
    private val settingsManager: SettingsManager,
    private val customCharacters: CustomCharacterRepository,
    private val lifeService: CompanionLifeService
) : ViewModel() {
    private val _uiState = MutableStateFlow<CompanionDetailUiState>(CompanionDetailUiState.Loading)
    val uiState: StateFlow<CompanionDetailUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null

    // Refresh on resume, retaining the same owner's content while a picker returns.
    fun setCompanion(companionId: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            currentUserProvider.userId.catch {
                _uiState.value = CompanionDetailUiState.Failure("无法读取当前账号，请稍后重试")
            }.collectLatest { userId ->
                val previous = _uiState.value as? CompanionDetailUiState.Content
                if (previous?.userId != userId || previous.character.id != companionId) {
                    _uiState.value = CompanionDetailUiState.Loading
                }
                try {
                    val character = characterCatalog.getCharacter(companionId)
                    if (character == null || character is ChatCharacter.Custom && character.userId != userId) {
                        _uiState.value = CompanionDetailUiState.Missing
                        return@collectLatest
                    }
                    val introduction: String
                    val background: String
                    val voiceConfig: VoiceConfig?
                    when (character) {
                        is ChatCharacter.BuiltIn -> {
                            introduction = companions.firstOrNull { it.id == character.id }?.description.orEmpty()
                            background = character.description
                            voiceConfig = null
                        }
                        is ChatCharacter.Custom -> {
                            val custom = customCharacters.getCharacterByIdForUser(companionId, userId)
                            if (custom == null || custom.userId != userId || custom.id != companionId) {
                                _uiState.value = CompanionDetailUiState.Missing
                                return@collectLatest
                            }
                            introduction = custom.description
                            background = custom.backstory
                            voiceConfig = custom.voiceConfig
                        }
                    }
                    val life = try {
                        withContext(Dispatchers.IO) { lifeService.summary(userId, companionId) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Daily life is optional; a failed projection must not block the profile.
                        null
                    }
                    // The last chat milestone is 500. Never materialize the whole conversation.
                    val history = messageRepository.getMessages(userId, companionId, 500, 0)
                        .map { messages -> messages.size to messages.firstOrNull()?.timestamp }
                    combine(history, settingsManager.getCompanionAvatarFlow(companionId)) { stats, avatar ->
                        CompanionDetailUiState.Content(userId, character, introduction, background, voiceConfig, life,
                            avatar, stats.first, stats.second)
                    }.collect { content ->
                        if (currentUserProvider.requireUserId() == userId) _uiState.value = content
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _uiState.value = CompanionDetailUiState.Failure("无法加载角色详情，请稍后重试")
                }
            }
        }
    }

    fun saveAvatar(avatarUrl: String?) {
        val current = _uiState.value as? CompanionDetailUiState.Content ?: return
        viewModelScope.launch {
            try {
                if (currentUserProvider.requireUserId() != current.userId) return@launch
                settingsManager.saveCompanionAvatar(current.userId, current.character.id, avatarUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (_uiState.value === current) _uiState.value = CompanionDetailUiState.Failure("头像保存失败")
            }
        }
    }
}
