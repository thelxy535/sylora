package com.companion.cc.domain.message

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.character.CharacterPromptResolver
import com.companion.cc.domain.character.CharacterReplyAssembler
import com.companion.cc.domain.character.InnerStateRepository
import com.companion.cc.domain.character.CompanionRhythmDefaults
import com.companion.cc.domain.character.CompanionMindEngine
import com.companion.cc.domain.character.SceneContinuityPolicy
import com.companion.cc.domain.character.ActionContinuityPolicy
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.engine.EmotionalEngine
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.model.Message
import com.companion.cc.domain.model.MessageRole
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.usecase.SendMessageUseCase
import com.companion.cc.util.NotificationHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDateTime

/**
 * V9PM 主动消息 v2：TA 先开口
 *
 * 触发条件由角色自身的清醒节奏、用户静默时段、打扰成本、未回复次数共同决定；
 * 每个角色独立计数，默认 24h ≤2 条且间隔 ≥5h，打扰成本高的角色更少更慢。
 * 消息以 ASSISTANT 角色入库（timestamp=now），用户打开 App 时已在对话流里；
 * 通知文案 = 消息内容本身（像微信），前台不重复提示。
 */
@HiltWorker
class ProactiveMessageWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val currentUserProvider: CurrentUserProvider,
    private val messageRepository: MessageRepository,
    private val characterPromptResolver: CharacterPromptResolver,
    private val characterReplyAssembler: CharacterReplyAssembler,
    private val sendMessageUseCase: SendMessageUseCase,
    private val emotionalEngine: EmotionalEngine,
    private val characterRepository: CustomCharacterRepository,
    private val innerStateRepository: InnerStateRepository,
    private val settingsManager: SettingsManager,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!settingsManager.isNotificationEnabled()) return Result.success()

        val userId = runCatching { currentUserProvider.requireUserId() }.getOrNull()
            ?: return Result.success()
        // 只评估最近对话过的角色；每个角色有独立的节奏、额度和冷却。
        val companionId = messageRepository.getLatestCompanionId(userId)
            ?: return Result.success()

        val customCharacter = runCatching {
            characterRepository.getCharacterByIdForUser(companionId, userId)
        }.getOrNull()
        // 脾气是内存态，进程重启后为默认值——主动决策前按角色人格重新注册。
        customCharacter?.let { custom ->
            emotionalEngine.setTemperament(
                companionId,
                TemperamentProfile.fromPersonality(custom.personality)
            )
        }
        val temperament = emotionalEngine.temperamentFor(companionId)
        val rhythm = customCharacter?.rhythm ?: CompanionRhythmDefaults.forCharacter(companionId)

        val now = LocalDateTime.now()
        val hourOfDay = now.hour + now.minute / 60.0
        // 先尊重角色自己的睡眠窗口，再叠加用户设置的静默时段。
        if (rhythm.isRestingAt(hourOfDay.toFloat())) return Result.success()
        val (quietStart, quietEnd) = settingsManager.quietHours()
        if (ProactiveEngine.isInQuietHours(hourOfDay, quietStart, quietEnd)) return Result.success()

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val scopedKey = "$userId:$companionId"
        val today = now.toLocalDate().toString()
        val dailyCap = when {
            temperament.interruptionCost >= 0.7f -> 1
            temperament.interruptionCost >= 0.4f -> 2
            else -> 3
        }
        val sentToday = if (prefs.getString(scoped(scopedKey, KEY_DATE), null) == today) {
            prefs.getInt(scoped(scopedKey, KEY_COUNT), 0)
        } else 0
        if (sentToday >= dailyCap) return Result.success()

        // getLatestMessagesOnce 按时间升序返回，这里从最新一条向前看。
        val recentNewestFirst = messageRepository
            .getLatestMessagesOnce(userId, companionId, limit = 8)
            .asReversed()
        // 连续两条主动消息都没得到回应时，先停下来，避免把沉默变成压力。
        val unanswered = recentNewestFirst.takeWhile { it.role != MessageRole.USER }
            .count { it.origin == "proactive" }
        if (unanswered >= 2) return Result.success()

        val baseGapHours = (4.0 + temperament.interruptionCost * 3.0 - temperament.shareImpulse)
            .coerceIn(3.0, 8.0)
        val gapHours = baseGapHours * (1.0 + unanswered * 0.5)
        val lastProactiveAt = prefs.getLong(scoped(scopedKey, KEY_LAST_AT), 0L)
        if (System.currentTimeMillis() - lastProactiveAt < (gapHours * 3_600_000L).toLong()) {
            return Result.success()
        }

        // 主动消息不重置“多久没聊天”；只以真实对话计时。
        val sinceLastChatMs = recentNewestFirst.firstOrNull { it.origin != "proactive" }
            ?.let { System.currentTimeMillis() - it.timestamp } ?: 0L
        val emotionalState = emotionalEngine.getEmotionalState(userId, companionId)
        val innerState = innerStateRepository.load(userId, companionId)
        val advanced = CompanionMindEngine.advance(
            previous = innerState,
            emotionalState = emotionalState,
            rhythm = rhythm,
            nowHour = hourOfDay,
            elapsedMs = sinceLastChatMs.coerceAtLeast(0L)
        )
        innerStateRepository.save(userId, companionId, advanced.state)
        val decision = ProactiveEngine.decide(
            temperament = temperament,
            state = emotionalState,
            sinceLastChatMs = sinceLastChatMs.coerceAtLeast(0L),
            nowHour = hourOfDay,
            quietHoursStart = quietStart,
            quietHoursEnd = quietEnd,
            rhythm = rhythm,
            innerState = advanced.state
        )
        if (!decision.shouldReachOut) return Result.success()

        val used = prefs.getString(scoped(scopedKey, KEY_USED), "")
            ?.split(SEP)
            ?.filter { it.isNotBlank() }
            .orEmpty()
        // 统一组装：主动消息也用角色配置 + 长期记忆 + 自我叙事（不附加情绪指令，降低打扰感）
        val content = if (ProactiveContentPolicy.shouldGenerateWithModel(advanced.state)) {
            generateProactiveContent(userId, companionId, now, decision.motivation, decision.interruptionCost)
        } else {
            null
        } ?: ProactiveMessagePool.pick(
            companionId,
            isMorning = now.hour < 12,
            recentUsed = used
        ).content

        val parsed = MessageContentParser.parse(content)
        val action = ActionContinuityPolicy.accept(parsed.action, advanced.state.recentAction)
        messageRepository.saveMessage(
            Message(
                id = "${System.currentTimeMillis()}_proactive",
                userId = userId,
                companionId = companionId,
                role = MessageRole.ASSISTANT,
                content = parsed.dialogue,
                timestamp = System.currentTimeMillis(),
                action = action,
                origin = "proactive",
            )
        )
        innerStateRepository.save(
            userId,
            companionId,
            SceneContinuityPolicy.update(
                advanced.state,
                parsed.dialogue,
                action,
                System.currentTimeMillis(),
                parsed.scene
            )
        )

        prefs.edit()
            .putLong(scoped(scopedKey, KEY_LAST_AT), System.currentTimeMillis())
            .putString(scoped(scopedKey, KEY_DATE), today)
            .putInt(scoped(scopedKey, KEY_COUNT), sentToday + 1)
            .putString(scoped(scopedKey, KEY_USED), (used + parsed.dialogue).takeLast(10).joinToString(SEP))
            .apply()

        NotificationHelper.sendProactiveMessageNotification(
            context,
            displayName(customCharacter?.name, companionId),
            parsed.dialogue,
            companionId
        )
        return Result.success()
    }

    /** 主动消息内容：优先角色化生成（带决策理由），失败回退本地池。 */
    private suspend fun generateProactiveContent(
        userId: String,
        companionId: String,
        now: LocalDateTime,
        motivation: String,
        interruptionCost: Float
    ): String? = runCatching {
        val resolved = characterPromptResolver.resolve(companionId)
        val baseSystem = resolved.config.prompts.system
        val prompt = characterReplyAssembler.assemble(
            baseSystem = baseSystem,
            userId = userId,
            companionId = companionId,
            query = "",
            includeTemperament = false
        )
        val state = innerStateRepository.load(userId, companionId)
        val continuity = listOfNotNull(
            state.unfinishedThought.takeIf { it.isNotBlank() }?.let { "你之前没说完的一点想法：$it" },
            state.caringAbout.takeIf { it.isNotBlank() }?.let { "你最近在意：$it" },
            state.lookingForwardTo.takeIf { it.isNotBlank() }?.let { "你最近期待：$it" }
            ,state.lifeThread.takeIf { it.isNotBlank() }?.let { "你自己的生活线：$it" },
            state.scene.takeIf { it.isNotBlank() }?.let { "你此刻还在：$it" },
            state.emotionalAftertaste.takeIf { it.isNotBlank() }?.let { "上一段互动留下的感觉：$it" },
            state.currentNeed.takeIf { it.isNotBlank() }?.let { "你此刻隐约想要：$it" },
            state.lastInteractionMeaning.takeIf { it.isNotBlank() }?.let { "刚才那段互动对你来说：$it" }
        ).joinToString("\n")
        val userLine = buildString {
            append("现在是${if (now.hour < 12) "早上" else "晚上"}。你心里想找用户说说话，动机是：$motivation。")
            if (continuity.isNotBlank()) {
                append("\n这是你和用户之间还带着的一点连续性：\n")
                append(continuity)
            }
            append("\n你有${if (interruptionCost >= 0.7f) "一点怕打扰对方的顾虑" else "足够的开口把握"}。自然地开口，两三句话，像平时说话一样。不要提到记忆、状态、系统或规则；如果没有自然的话，就宁愿只发一句具体的话。不要为了证明自己主动而硬找话题。")
            append("\n")
            append(ProactiveMessageGuidance.build(motivation, interruptionCost, continuity))
        }
        sendMessageUseCase(
            systemPrompt = prompt,
            conversationHistory = listOf(mapOf("role" to "user", "content" to userLine)),
            apiParams = ApiParameters(
                temperature = 0.8,
                topP = 0.9,
                maxTokens = 120,
                frequencyPenalty = 0.2,
                presencePenalty = 0.3
            )
        ).trim().takeIf { it.isNotBlank() && it.length <= 160 }
    }.getOrNull()

    private fun displayName(customName: String?, companionId: String): String {
        if (!customName.isNullOrBlank()) return customName
        return when {
            companionId.contains("muse", ignoreCase = true) -> "缪斯"
            companionId.contains("xiaocan", ignoreCase = true) -> "小璨"
            else -> "TA"
        }
    }

    private fun scoped(key: String, field: String) = "$key:$field"

    private companion object {
        const val PREFS_NAME = "proactive_messages"
        const val KEY_LAST_AT = "last_proactive_at"
        const val KEY_DATE = "proactive_date"
        const val KEY_COUNT = "proactive_count_today"
        const val KEY_USED = "proactive_used_recent"
        const val SEP = "\u0001"
    }
}
