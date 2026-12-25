package com.companion.cc.domain.schedule

import androidx.room.withTransaction
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.local.entity.ScheduleEntity
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.character.CompanionRhythmDefaults
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.UnknownCharacterException
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.message.HOUR_MS
import com.companion.cc.domain.message.ProactiveEngine
import com.companion.cc.domain.message.ProactiveInteraction
import com.companion.cc.domain.message.confirmedByUser
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.usecase.SendMessageUseCase
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/** A timer does not authorize recalling a deleted or suppressed memory. */
class ScheduleActionExecutor @Inject constructor(
    private val sendMessage: SendMessageUseCase,
    private val characterPromptResolver: CharacterPromptResolver,
    private val characterReplyAssembler: CharacterReplyAssembler,
    private val messageRepository: MessageRepository,
    private val settings: SettingsManager,
    private val identity: CurrentUserProvider,
    private val characters: CustomCharacterRepository,
    private val states: InnerStateRepository,
    private val database: AppDatabase
) {
    suspend fun execute(schedule: ScheduleEntity): ScheduleDelivery {
        val character = schedule.characterId
        val user = schedule.userId
        if (identity.requireUserId() != user) return ScheduleDelivery.DEFER
        val dao = database.scheduleDao()
        if (dao.find(user, character, schedule.id) != schedule) return ScheduleDelivery.INVALIDATED
        val custom = characters.getCharacterByIdForUser(character, user)
        val rhythm = custom?.rhythm ?: CompanionRhythmDefaults.forCharacter(character)
        val initial = blocked(schedule, rhythm, ZonedDateTime.now())
        if (initial == ScheduleDelivery.DEFER || initial == ScheduleDelivery.INVALIDATED) return initial
        val content = if (initial == null) draft(schedule) else null
        return database.withTransaction {
            if (dao.find(user, character, schedule.id) != schedule ||
                characters.getCharacterByIdForUser(character, user) != custom) return@withTransaction ScheduleDelivery.INVALIDATED
            val now = ZonedDateTime.now()
            val timestamp = now.toInstant().toEpochMilli()
            val result = when {
                identity.requireUserId() != user -> ScheduleDelivery.DEFER
                content == null -> ScheduleDelivery.MISSED
                schedule.prompt.startsWith(PROMPT_PREFIX) && !confirmed(schedule, timestamp) -> ScheduleDelivery.MISSED
                else -> blocked(schedule, rhythm, now) ?: ScheduleDelivery.SENT
            }
            if (result == ScheduleDelivery.SENT && content != null) {
                val message = Message(id = "schedule:${schedule.id}:${schedule.nextRunAt}", userId = user, companionId = character,
                    role = MessageRole.ASSISTANT, content = content, timestamp = timestamp, origin = "proactive")
                if (messageRepository.saveMessagesIgnoringExisting(listOf(message)) != 1) return@withTransaction ScheduleDelivery.INVALIDATED
            }
            schedule.afterDelivery(result, timestamp)?.let { dao.update(it) }
            result
        }
    }

    internal suspend fun blocked(schedule: ScheduleEntity, rhythm: CompanionRhythm, now: ZonedDateTime): ScheduleDelivery? {
        val timestamp = now.toInstant().toEpochMilli()
        if (timestamp < schedule.nextRunAt || schedule.status != "ACTIVE") return ScheduleDelivery.INVALIDATED
        if (timestamp - schedule.nextRunAt >= 24 * HOUR_MS) return ScheduleDelivery.MISSED
        val user = schedule.userId
        val character = schedule.characterId
        if (identity.requireUserId() != user) return ScheduleDelivery.DEFER
        if (!settings.isNotificationEnabled() || settings.isConversationMuted(user, character)) return ScheduleDelivery.MISSED
        val hour = now.hour + now.minute / 60.0
        val (start, end) = settings.quietHours()
        if (rhythm.isRestingAt(hour.toFloat()) || ProactiveEngine.isInQuietHours(hour, start, end)) return ScheduleDelivery.DEFER
        val state = states.load(user, character)
        if (state.contactPaused || state.relationshipStage == "需要修复") return ScheduleDelivery.MISSED
        val history = messageRepository.getLatestMessagesOnce(user, character, 16)
        val interaction = ProactiveInteraction.from(history) ?: return ScheduleDelivery.MISSED
        if (timestamp - interaction.lastChatAt < interaction.tone.waitHours * HOUR_MS) return ScheduleDelivery.DEFER
        return null
    }

    private suspend fun confirmed(schedule: ScheduleEntity, now: Long): Boolean {
        val scope = MemoryScopeKey.forCharacter(schedule.userId, schedule.characterId)
        val promise = schedule.prompt.removePrefix(PROMPT_PREFIX)
        return database.memoryNodeDao().findActiveByKind(scope, "commitment", now, 100).any {
            it.content == promise && it.createdAt <= schedule.createdAt && database.confirmedByUser(it, scope, now)
        }
    }

    private suspend fun draft(schedule: ScheduleEntity): String? {
        val character = schedule.characterId
        val user = schedule.userId
        val config = try {
            characterPromptResolver.resolve(character).config
        } catch (_: UnknownCharacterException) {
            return null
        }
        // Keep confirmed reminders on-device. Quote the wording without claiming an outcome or a user promise.
        if (schedule.prompt.startsWith(PROMPT_PREFIX)) {
            val promise = schedule.prompt.removePrefix(PROMPT_PREFIX)
            return when (character) {
                "muse" -> "没忘。之前记下的是：「$promise」。"
                "xiaocan" -> "来捎个小提醒啦，之前记下的是：「$promise」。"
                else -> "按之前的约定提醒一下：「$promise」。"
            }
        }
        val prompt = characterReplyAssembler.assemble(config.prompts.system, user, character, includeTemperament = false)
        if (identity.requireUserId() != user || !settings.isNotificationEnabled() || settings.isConversationMuted(user, character)) return null
        return try {
            sendMessage(
                systemPrompt = prompt,
                conversationHistory = listOf(mapOf("role" to "user", "content" to "按计划简短提醒，不假设完成情况，不催回复：${schedule.prompt}")),
                apiParams = ApiParameters(0.7, 0.9, 200, 0.0, 0.0)
            ).trim().takeIf { it.isNotBlank() && it.length <= 200 } ?: schedule.prompt
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            schedule.prompt
        }
    }

    private companion object {
        const val PROMPT_PREFIX = "【承诺】"
    }
}
