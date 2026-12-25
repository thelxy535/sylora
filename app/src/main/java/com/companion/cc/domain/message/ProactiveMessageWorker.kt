package com.companion.cc.domain.message

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.ActionContinuityPolicy
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.CompanionMindEngine
import com.companion.cc.domain.character.CompanionRhythmDefaults
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.SpeechMannerGuidance
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.EmotionalStateCodec
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.usecase.SendMessageUseCase
import com.companion.cc.util.NotificationHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/** Polling projects the character's state in memory only. Foreground chat owns all state transitions. */
@HiltWorker
class ProactiveMessageWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val currentUserProvider: CurrentUserProvider,
    private val database: AppDatabase,
    private val messageRepository: MessageRepository,
    private val characterPromptResolver: CharacterPromptResolver,
    private val characterReplyAssembler: CharacterReplyAssembler,
    private val sendMessageUseCase: SendMessageUseCase,
    private val characterRepository: CustomCharacterRepository,
    private val innerStateRepository: InnerStateRepository,
    private val settingsManager: SettingsManager,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = checkForContact { ZonedDateTime.now() }

    internal suspend fun checkForContact(clock: () -> ZonedDateTime): Result {
        if (!settingsManager.isNotificationEnabled()) return Result.success()
        val userId = activeUser() ?: return Result.success()
        val companionId = messageRepository.getLatestCompanionId(userId) ?: return Result.success()
        val custom = characterRepository.getCharacterByIdForUser(companionId, userId)
        val temperament = custom?.let { TemperamentProfile.fromPersonality(it.personality) } ?: TemperamentProfile.DEFAULT
        val rhythm = custom?.rhythm ?: CompanionRhythmDefaults.forCharacter(companionId)
        val now = clock()
        val nowMs = now.toInstant().toEpochMilli()
        val (quietStart, quietEnd) = settingsManager.quietHours()
        if (rhythm.isRestingAt(now.hourOfDay.toFloat()) ||
            ProactiveEngine.isInQuietHours(now.hourOfDay, quietStart, quietEnd)
        ) return Result.success()

        val history = messageRepository.getLatestMessagesOnce(userId, companionId, limit = HISTORY_LIMIT)
        val interaction = ProactiveInteraction.from(history) ?: return Result.success()
        if (nowMs - interaction.lastChatAt < interaction.tone.waitHours * HOUR_MS) return Result.success()
        val prefs = applicationContext.getSharedPreferences("proactive_messages", Context.MODE_PRIVATE)
        val key = "$userId:$companionId"
        val today = now.toLocalDate().toString()
        val sentToday = if (prefs.getString("$key:proactive_date", null) == today) {
            prefs.getInt("$key:proactive_count_today", 0)
        } else 0
        val lastSent = prefs.getLong("$key:last_proactive_at", 0L)
        val recentProactive = messageRepository.getProactiveMessagesOnce(userId, companionId, limit = 10)
        if (!interaction.withinBudget(temperament, nowMs, lastSent, sentToday, recentProactive)) return Result.success()

        val snapshot = settingsManager.loadEmotionSnapshot(key)
        // Restore on a private engine: a cold worker must not reset the foreground session or its clock.
        val emotion = EmotionalStateCodec.decode(snapshot)?.let { saved ->
            EmotionalEngine().apply {
                setTemperament(companionId, temperament)
                setEmotionalState(userId, companionId, saved)
            }.applyTimeDecay(userId, companionId)
        } ?: EmotionalState.default()
        val inner = innerStateRepository.load(userId, companionId)
        val elapsed = nowMs - maxOf(inner.lastInteractionAt, interaction.lastChatAt)
        val projected = CompanionMindEngine.advance(inner, emotion, rhythm, now.hourOfDay, elapsed).state
        val recent = elapsed < 48 * HOUR_MS
        val tone = if (recent) interaction.tone else ProactiveTone.NEUTRAL
        val decision = ProactiveEngine.decide(
            temperament, emotion, elapsed, now.hourOfDay, quietStart, quietEnd, rhythm, projected, tone
        )
        if (!decision.shouldReachOut) return Result.success()

        val selection = settingsManager.localModelIdFlow.first()
        val config = try {
            characterPromptResolver.resolve(companionId).config
        } catch (_: UnknownCharacterException) {
            return Result.success()
        }
        val period = ProactivePeriod.at(now.hour)
        val used = recentProactive.asReversed().map { it.content }
        val cue = ProactiveContentPolicy.continuity(projected, recent)
        val generated = if (cue.isNotEmpty()) {
            val prompt = characterReplyAssembler.assemble(
                baseSystem = config.prompts.system,
                userId = userId,
                companionId = companionId,
                query = "",
                includeTemperament = false
            )
            if (activeUser() != userId || settingsManager.localModelIdFlow.first() != selection ||
                !settingsManager.isNotificationEnabled()
            ) return Result.success()
            val opening = buildString {
                if (custom != null) {
                    appendLine(SpeechMannerGuidance.build(
                        custom.personality, custom.behaviorRules ?: BehaviorRules.default(), custom.exampleDialogues
                    ))
                }
                append(ProactiveMessageGuidance.opening(period, inner.relationshipStage, tone, decision, cue))
            }
            generate(prompt, opening)?.let { ProactiveContentPolicy.parseGenerated(it, used) }
        } else null
        val dialogue = generated?.dialogue ?: ProactiveMessagePool.pick(companionId, period, used, tone, inner.relationshipStage)
        val action = ActionContinuityPolicy.accept(generated?.action, inner.recentAction)

        // Generation can take minutes. A switch, new chat, edited character or quiet period invalidates the draft.
        if (activeUser() != userId || settingsManager.localModelIdFlow.first() != selection ||
            settingsManager.loadEmotionSnapshot(key) != snapshot || innerStateRepository.load(userId, companionId) != inner ||
            !settingsManager.isNotificationEnabled()
        ) return Result.success()
        val (start, end) = settingsManager.quietHours()
        val sentAt = database.withTransaction {
            if (messageRepository.getLatestCompanionId(userId) != companionId ||
                messageRepository.getLatestMessagesOnce(userId, companionId, HISTORY_LIMIT) != history ||
                characterRepository.getCharacterByIdForUser(companionId, userId) != custom
            ) return@withTransaction null
            val sent = clock()
            if (sent < now || sent.toLocalDate() != now.toLocalDate() || ProactivePeriod.at(sent.hour) != period ||
                rhythm.isRestingAt(sent.hourOfDay.toFloat()) || ProactiveEngine.isInQuietHours(sent.hourOfDay, start, end)
            ) return@withTransaction null
            currentCoroutineContext().ensureActive()
            val timestamp = sent.toInstant().toEpochMilli()
            val message = Message(
                id = "${timestamp}_proactive", userId = userId, companionId = companionId,
                role = MessageRole.ASSISTANT, content = dialogue, timestamp = timestamp,
                action = action, origin = "proactive"
            )
            timestamp.takeIf { messageRepository.saveMessagesIgnoringExisting(listOf(message)) == 1 }
        } ?: return Result.success()

        prefs.edit()
            .putLong("$key:last_proactive_at", sentAt)
            .putString("$key:proactive_date", today)
            .putInt("$key:proactive_count_today", sentToday + 1)
            .apply()
        NotificationHelper.sendProactiveMessageNotification(applicationContext, config.name, dialogue, companionId)
        return Result.success()
    }

    private suspend fun activeUser() = try {
        currentUserProvider.requireUserId()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalStateException) {
        null
    }

    /** Exactly one routed request. On failure the only alternative is offline copy. */
    private suspend fun generate(prompt: String, opening: String): String? = try {
        sendMessageUseCase(
            systemPrompt = prompt,
            conversationHistory = listOf(mapOf("role" to "user", "content" to opening)),
            apiParams = ApiParameters(0.8, 0.9, 120, 0.2, 0.3)
        ).trim()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private val ZonedDateTime.hourOfDay get() = hour + minute / 60.0

    private companion object {
        const val HISTORY_LIMIT = 16
    }
}
