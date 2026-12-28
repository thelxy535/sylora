package com.companion.cc.domain.message

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.character.PhysiologyHistory
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.character.ActionContinuityPolicy
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.CompanionLife
import com.companion.cc.domain.character.LifeArchive
import com.companion.cc.domain.group.AutonomousGroupChat
import com.companion.cc.domain.character.lifeInterests
import com.companion.cc.domain.character.CompanionMindEngine
import com.companion.cc.domain.character.CompanionRhythmDefaults
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.SpeechMannerGuidance
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.MemoryScopeKey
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

/** Foreground chat owns private emotional transitions. Group polling has its own opt-in and budget. */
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
    private val groups: AutonomousGroupChat? = null,
    private val archive: LifeArchive? = null,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val result = checkForContact { ZonedDateTime.now() }
        try {
            groups?.poll()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A group model failure must not retry a completed private notification.
            currentCoroutineContext().ensureActive()
        }
        return result
    }

    internal suspend fun checkForContact(clock: () -> ZonedDateTime): Result {
        if (!settingsManager.isNotificationEnabled()) return Result.success()
        val userId = activeUser() ?: return Result.success()
        val companionId = messageRepository.getLatestCompanionId(userId) ?: return Result.success()
        if (settingsManager.isConversationMuted(userId, companionId)) return Result.success()
        val custom = characterRepository.getCharacterByIdForUser(companionId, userId)
        val temperament = custom?.let { TemperamentProfile.fromPersonality(it.personality) } ?: TemperamentProfile.forCharacter(companionId)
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

        val lowDisturbance = when {
            custom != null -> MemoryCapturePreference.from(custom.personality.customTraits)
            companionId == "muse" || companionId == "xiaocan" ->
                settingsManager.builtInMemoryPreference(MemoryScopeKey.forCharacter(userId, companionId)).first()
            else -> MemoryCapturePreference.ASK_FIRST
        } == MemoryCapturePreference.LOW_DISTURBANCE
        if (lowDisturbance && (nowMs - interaction.lastChatAt < 24 * HOUR_MS ||
                nowMs - lastSent < 72 * HOUR_MS || recentProactive.any { nowMs - it.timestamp < 72 * HOUR_MS })) return Result.success()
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
        if (inner.contactPaused) return Result.success()
        val startOfDay = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
        val occasion = if (!lowDisturbance && sentToday == 0 && (tone == ProactiveTone.NEUTRAL || tone == ProactiveTone.WARM) &&
            recentProactive.none { it.timestamp >= startOfDay }) {
            ConfirmedOccasion.find(database, userId, companionId, now)
                ?.takeUnless { it.topic in custom?.behaviorRules?.avoidTopics.orEmpty() }
        } else null
        val decision = ProactiveEngine.decide(
            temperament, emotion, elapsed, now.hourOfDay, quietStart, quietEnd, rhythm, projected, tone, occasion != null
        )
        if (!decision.shouldReachOut) return Result.success()

        val selection = settingsManager.localModelIdFlow.first()
        val character = try {
            characterPromptResolver.resolve(companionId)
        } catch (_: UnknownCharacterException) {
            return Result.success()
        }
        val config = character.config
        val physiology = PhysiologyHistory(database)
        val profile = character.bodyProfile("")
        suspend fun deferInitiative(at: ZonedDateTime) = physiology.privateSnapshot(
            userId, companionId, profile, at.toInstant().toEpochMilli(), at.zone
        ).deferInitiative
        if (activeUser() != userId || deferInitiative(now)) return Result.success()

        val period = ProactivePeriod.at(now.hour)
        val used = recentProactive.asReversed().map { it.content }
        val life = CompanionLife(inner.relationshipStage, rhythm, custom?.lifeInterests().orEmpty())
        val summary = (archive ?: LifeArchive(database)).summary(userId, companionId, life, now.toLocalDateTime(), projected, elapsed)
        val cue = ProactiveContentPolicy.continuity(projected, recent)
        val gentle = tone == ProactiveTone.GENTLE || tone == ProactiveTone.BUSY
        val generated = if (occasion == null && !gentle && cue.isNotEmpty() && !lowDisturbance) {
            val prompt = characterReplyAssembler.assemble(
                baseSystem = config.prompts.system,
                userId = userId,
                companionId = companionId,
                query = "",
                includeTemperament = false
            )
            if (activeUser() != userId || settingsManager.localModelIdFlow.first() != selection ||
                !settingsManager.isNotificationEnabled() || settingsManager.isConversationMuted(userId, companionId)
            ) return Result.success()
            val opening = buildString {
                if (custom != null) {
                    appendLine(SpeechMannerGuidance.build(
                        custom.personality, custom.behaviorRules ?: BehaviorRules.default(), custom.exampleDialogues
                    ))
                }
                appendLine(summary.guidance(continuing = false))
                append(ProactiveMessageGuidance.opening(period, inner.relationshipStage, tone, decision, cue))
            }
            generate(prompt, opening)?.let { ProactiveContentPolicy.parseGenerated(it, used) }
        } else null
        val offline = summary.event + if (companionId == "xiaocan") "！" else "。"
        val dialogue = occasion?.encouragement(companionId) ?: generated?.dialogue
            ?: offline.takeIf { !gentle && it !in used }
            ?: ProactiveMessagePool.pick(companionId, period, used, tone, inner.relationshipStage)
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
            if (occasion != null && ConfirmedOccasion.find(database, userId, companionId, sent) != occasion) return@withTransaction null
            // A new group activity can change the private snapshot without changing the chat history.
            if (deferInitiative(sent) || activeUser() != userId || !settingsManager.isNotificationEnabled() ||
                settingsManager.isConversationMuted(userId, companionId)
            ) return@withTransaction null
            currentCoroutineContext().ensureActive()
            val timestamp = sent.toInstant().toEpochMilli()
            val message = Message(
                id = "${java.util.UUID.randomUUID()}_proactive", userId = userId, companionId = companionId,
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
        if (activeUser() == userId && !settingsManager.isConversationMuted(userId, companionId)) {
            val preview = if (occasion != null || custom != null) "给你留了一条消息" else dialogue
            NotificationHelper.sendProactiveMessageNotification(applicationContext, settingsManager, config.name, preview, companionId)
        }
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
