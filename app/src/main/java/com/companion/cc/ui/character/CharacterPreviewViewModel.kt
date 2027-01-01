package com.companion.cc.ui.character

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.mapper.CustomCharacterPromptMapper
import com.companion.cc.domain.character.*
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.message.MessageContentParser
import com.companion.cc.domain.model.*
import com.companion.cc.domain.usecase.StreamSendMessageUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** No repository, shared emotional session, or saved conversation is touched by a rehearsal. */
internal class CharacterRehearsal(private val card: CustomCharacter, private val clock: Clock = Clock.systemDefaultZone()) {
    private val profile = TemperamentProfile.fromPersonality(card.personality)
    private val engine = EmotionalEngine()
    private val book = CharacterBookEngine()
    private val config = CustomCharacterPromptMapper.toCompanionConfig(card)
    val greeting = config.prompts.greeting.first()
    val params = ApiParameters(temperature = config.apiParameters.temperature.toDouble(), topP = 0.9,
        maxTokens = 600, frequencyPenalty = 0.3, presencePenalty = 0.3)
    private var emotion = EmotionalState.default()
    private var mind = PersonalLife.initial(InnerState(relationshipStage = "初识"), card)
    private var lastAssistantReply = ""
    val attitude get() = emotion.attitude

    data class Turn(val prompt: String, val input: String, val state: InnerState, val emotion: EmotionalState)

    fun prepare(input: String, previousAsked: Boolean, previousReply: String = ""): Turn {
        val ms = clock.millis()
        val now = Instant.ofEpochMilli(ms).atZone(clock.zone).toLocalDateTime()
        val last = mind.lastInteractionAt.takeIf { it in 1..ms }
        val gap = last?.let { ms - it }
        val continuing = gap != null && gap < RecentActivity.WINDOW_MS
        val before = if (continuing) mind else mind.withoutScene()
        val next = engine.nextState(emotion, input, profile)
        val advanced = CompanionMindEngine.advance(before, next, card.rhythm, now.hour + now.minute / 60.0, gap ?: 0)
        val state = advanced.state
        val life = CompanionLife(state.relationshipStage, card.rhythm, card.lifeInterests())
        val prompt = buildString {
            appendLine(config.prompts.system)
            appendLine(TimeAwarenessBuilder.build(ms, last, null, null, clock.zone))
            appendLine(life.guidance(now, continuing = true))
            val justAsked = continuing && (previousAsked || CustomCharacterTurnGuidance.askedQuestion(lastAssistantReply))
            val focus = PersonalLife.focus(card, now, state, input, continuing, clock.zone,
                previousReply = previousReply.ifBlank { lastAssistantReply }, justAsked = justAsked)
            if (!continuing && last != null) appendLine("相隔已有一段时间，旧的动作、位置不代表现在。")
            ConversationContinuityGuard.forQuery(input).takeIf(String::isNotBlank)?.let { appendLine(it) }
            appendLine("先回应这句话，别例行反问。动作可省略，另起一行写[动作: ...]；仅在真实转场时另写[场景: 地点=...; 房间=...; 姿态=...; 穿着=...; 手持=...]。")
            appendLine(book.buildInjection(card.characterBook, input).block)
            val felt = next.copy(energy = state.energy)
            appendLine(TemperamentDirective.build(felt, profile))
            appendLine(CustomCharacterTurnGuidance.build(
                card = card,
                state = state,
                emotion = felt,
                query = input,
                temperament = profile,
                continuing = continuing,
                focus = focus,
                rhythmCue = advanced.cue
            ))
            appendLine(RelationshipRepairContext.build(felt, state, profile))
        }
        return Turn(prompt, input, state, next)
    }

    /** Commit only a complete reply. A failed network call is not an interaction. */
    fun accept(turn: Turn, raw: String): Pair<String, String?> {
        val parsed = MessageContentParser.parse(raw)
        require(parsed.dialogue.isNotBlank())
        val action = ActionContinuityPolicy.accept(parsed.action, turn.state.recentAction)
        val now = clock.millis()
        val updated = InnerStateTransition.afterInteraction(turn.state, profile, turn.emotion, turn.input, now)
        val scene = SceneContinuityPolicy.update(updated, parsed.dialogue, action, now, parsed.scene)
        mind = PersonalLife.remember(card, turn.state, scene, turn.input, parsed.dialogue, now)
        emotion = turn.emotion
        lastAssistantReply = parsed.dialogue
        return parsed.dialogue to action
    }
}

@HiltViewModel
class CharacterPreviewViewModel @Inject constructor(
    private val streamSendMessageUseCase: StreamSendMessageUseCase
) : ViewModel() {
    data class PreviewMessage(val role: MessageRole, val content: String, val timestamp: Long,
        val isStreaming: Boolean = false, val action: String? = null)

    private val draft = CharacterPreviewStore.draft.value
    private val session = draft?.let { CharacterRehearsal(it) }
    private var pending: Job? = null
    private val _messages = MutableStateFlow(listOfNotNull(session?.let {
        PreviewMessage(MessageRole.ASSISTANT, it.greeting, System.currentTimeMillis())
    }))
    val messages = _messages.asStateFlow()
    private val _isSending = MutableStateFlow(false)
    val isSending = _isSending.asStateFlow()
    private val _attitude = MutableStateFlow(Attitude.NEUTRAL)
    val attitude = _attitude.asStateFlow()
    private val _failed = MutableStateFlow<String?>(null)
    val failed = _failed.asStateFlow()

    init {
        viewModelScope.launch {
            CharacterPreviewStore.draft.collect { current ->
                if (current !== draft) {
                    pending?.cancel()
                    _messages.value = emptyList()
                    _failed.value = null
                    _attitude.value = Attitude.NEUTRAL
                }
            }
        }
    }

    override fun onCleared() {
        if (CharacterPreviewStore.draft.value === draft) CharacterPreviewStore.clear()
        super.onCleared()
    }

    fun send(text: String): Boolean {
        val rehearsal = session ?: return false
        val content = text.trim()
        if (content.isEmpty() || _isSending.value || CharacterPreviewStore.draft.value !== draft) return false
        _isSending.value = true
        _failed.value = null
        val before = _messages.value
        pending = viewModelScope.launch {
            try {
                val previous = before.lastOrNull { it.role == MessageRole.ASSISTANT }
                val turn = rehearsal.prepare(
                    content,
                    previous?.content?.any { it == '?' || it == '？' } == true,
                    previous?.content.orEmpty()
                )
                val now = System.currentTimeMillis()
                val conversation = before + PreviewMessage(MessageRole.USER, content, now)
                val history = conversation.takeLast(12).map {
                    mapOf("role" to if (it.role == MessageRole.ASSISTANT) "assistant" else "user", "content" to it.content)
                }
                val placeholder = PreviewMessage(MessageRole.ASSISTANT, "", now, isStreaming = true)
                _messages.value = conversation + placeholder
                val raw = StringBuilder()
                streamSendMessageUseCase(turn.prompt, history, rehearsal.params).collect { chunk ->
                    if (CharacterPreviewStore.draft.value !== draft) throw CancellationException()
                    raw.append(chunk)
                    val visible = MessageContentParser.parseStream(raw.toString()).dialogue
                    _messages.value = conversation + placeholder.copy(content = visible)
                }
                if (CharacterPreviewStore.draft.value !== draft) return@launch
                val (dialogue, action) = rehearsal.accept(turn, raw.toString())
                _attitude.value = rehearsal.attitude
                _messages.value = conversation + placeholder.copy(content = dialogue, action = action, isStreaming = false)
            } catch (e: CancellationException) {
                if (CharacterPreviewStore.draft.value === draft) _messages.value = before
                throw e
            } catch (_: Exception) {
                if (CharacterPreviewStore.draft.value === draft) {
                    _messages.value = before
                    _failed.value = content
                }
            } finally {
                _isSending.value = false
            }
        }
        return true
    }
}
