package com.companion.cc.domain.engine

import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.Attitude
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 情感引擎
 *
 * 管理 AI 伴侣的情感状态：
 * - 情绪识别：分析用户消息的情感倾向
 * - 情绪转换：根据对话内容动态调整情绪
 * - 状态更新：更新精力、好感度、压力值
 * - 回复调整：根据情感状态调整回复语气
 *
 * 参考 Moeru-AI 的情感系统
 */
@Singleton
class EmotionalEngine @Inject constructor() {
    // 当前情感状态（每个伴侣独立）
    // Key: "userId:companionId"
    private val emotionalStates = ConcurrentHashMap<String, EmotionalState>()

    // 当前状态的 StateFlow
    private val _currentState = MutableStateFlow(EmotionalState.default())
    val currentState: StateFlow<EmotionalState> = _currentState.asStateFlow()

    private var currentKey: String = ""

    // V9 造人：脾气参数（按 companionId 注册，未注册用默认档）
    private val temperaments = ConcurrentHashMap<String, TemperamentProfile>()

    /** 注册/覆盖角色脾气（角色配置接入后由上层调用） */
    fun setTemperament(companionId: String, profile: TemperamentProfile) {
        temperaments[companionId] = profile
    }

    fun temperamentFor(companionId: String): TemperamentProfile =
        temperaments[companionId] ?: TemperamentProfile.DEFAULT

    /**
     * 设置当前会话
     */
    fun setCurrentSession(userId: String, companionId: String) {
        currentKey = getKey(userId, companionId)
        _currentState.value = getEmotionalState(userId, companionId)
    }

    /**
     * 检测情感（简化版）
     */
    fun detectEmotion(message: String) {
        if (currentKey.isEmpty()) return

        val temperament = temperamentFor(currentKey.substringAfter(':', ""))
        val sentiment = analyzeSentiment(message)

        val newState = evolve(_currentState.value, sentiment, message, temperament)
        emotionalStates[currentKey] = newState
        _currentState.value = newState
    }

    /**
     * 获取当前情感状态
     *
     * @param userId 用户ID
     * @param companionId 伴侣ID
     * @return 当前情感状态
     */
    fun getEmotionalState(userId: String, companionId: String): EmotionalState {
        val key = getKey(userId, companionId)
        return emotionalStates.getOrPut(key) { EmotionalState.default() }
    }

    /**
     * 处理用户消息，更新情感状态
     *
     * @param userId 用户ID
     * @param companionId 伴侣ID
     * @param userMessage 用户消息
     * @return 更新后的情感状态
     */
    fun processMessage(
        userId: String,
        companionId: String,
        userMessage: String
    ): EmotionalState {
        val newState = nextState(getEmotionalState(userId, companionId), userMessage, temperamentFor(companionId))
        setEmotionalState(userId, companionId, newState)
        return newState
    }

    internal fun nextState(current: EmotionalState, message: String, temperament: TemperamentProfile): EmotionalState =
        evolve(current, analyzeSentiment(message), message, temperament)

    /**
     * V9 造人：由一条用户消息演化内在状态（脾气调制情绪幅度 + 态度状态机）
     */
    private fun evolve(
        current: EmotionalState,
        sentiment: Float,
        message: String,
        temperament: TemperamentProfile
    ): EmotionalState {
        // 敏感度放大情绪波动（主要放大负面——气性）
        val amp = 1f + (temperament.sensitivity - 0.5f) * 0.8f
        val effective = if (sentiment < 0f) sentiment * amp else sentiment

        // Distress is a cue for concern, not a provocation or a loss of affection.
        val concerned = DISTRESS.containsMatchIn(message) && !DIRECTED.containsMatchIn(message)
        val relational = if (concerned) 0f else effective
        var newAffection = adjustAffection(current.affection, relational)
        val newEnergy = adjustEnergy(current.energy)
        val newStress = adjustStress(current.stress, relational)
        val newMood = when {
            concerned -> Mood.ANXIOUS
            newEnergy < 0.28f && effective in -0.1f..0.1f -> Mood.TIRED
            else -> calculateNewMood(current.mood, effective)
        }

        val oldAttitude = current.attitude
        val newAttitude = evolveAttitude(oldAttitude, relational, message, temperament)

        // 和好：台阶被接住之后，好感比没吵过更亲一点
        if (oldAttitude.isUpsetOrCold() && !newAttitude.isUpsetOrCold()) {
            newAffection = (newAffection + 0.04f).coerceIn(0f, 1f)
        }

        return current.copy(
            mood = newMood,
            energy = newEnergy,
            affection = newAffection,
            stress = newStress,
            attitude = newAttitude,
            timestamp = System.currentTimeMillis()
        )
    }

    /**
     * V9 造人：态度状态机。
     * WARM/NEUTRAL ←→ UPSET（可被道歉/示好修复）；UPSET 被继续拱火 → COLD；
     * COLD 只认真诚台阶，先松动回 UPSET，不直接和好。
     */
    private fun evolveAttitude(
        current: Attitude,
        sentiment: Float,
        message: String,
        temperament: TemperamentProfile
    ): Attitude {
        val apology = REPAIR_KEYWORDS.any { message.contains(it) }
        // 敏感的人被点着的门槛更低
        val provocation = -0.35f + temperament.sensitivity * 0.2f

        return when (current) {
            Attitude.WARM, Attitude.NEUTRAL -> when {
                // 生不生气由敏感度决定；别扭度只决定进不进冷战、要哄几次
                sentiment <= provocation -> Attitude.UPSET
                sentiment > 0.45f -> Attitude.WARM
                else -> current
            }
            Attitude.UPSET -> when {
                apology && sentiment >= -0.1f -> Attitude.NEUTRAL
                sentiment >= 0.3f && temperament.stubbornness <= 0.6f -> Attitude.NEUTRAL
                sentiment <= -0.2f && temperament.stubbornness >= 0.45f -> Attitude.COLD
                else -> current
            }
            Attitude.COLD -> when {
                (apology && sentiment >= 0f) || sentiment >= 0.15f + temperament.stubbornness * 0.2f -> Attitude.UPSET
                else -> current
            }
        }
    }

    /**
     * V9 造人：时间衰减——重启/隔天回来时调用。
     * 压力向基线回落；闹别扭随气消速度自然软化；冷战很久之后也只是淡化成正常（伤过就是伤过）。
     */
    fun applyTimeDecay(userId: String, companionId: String): EmotionalState {
        val key = getKey(userId, companionId)
        val state = emotionalStates.getOrPut(key) { EmotionalState.default() }
        val temperament = temperamentFor(companionId)

        val elapsedHours = ((System.currentTimeMillis() - state.timestamp).coerceAtLeast(0L)) / 3_600_000f
        if (elapsedHours < 0.25f) return state

        val decayPerHour = 0.08f + temperament.grudgeDecay * 0.25f
        val newStress = (state.stress - decayPerHour * elapsedHours).coerceAtLeast(minOf(state.stress, 0.3f))

        val softenAfterMinutes = 45f + (1f - temperament.grudgeDecay) * 135f
        val newAttitude = when {
            state.attitude == Attitude.UPSET && elapsedHours * 60f >= softenAfterMinutes -> Attitude.NEUTRAL
            state.attitude == Attitude.COLD && elapsedHours >= 48f -> Attitude.NEUTRAL
            else -> state.attitude
        }

        val mood = when {
            elapsedHours >= 6f && !newAttitude.isUpsetOrCold() -> Mood.CALM
            elapsedHours >= 1f && state.mood == Mood.EXCITED -> Mood.CONTENT
            else -> state.mood
        }
        val energy = (state.energy + elapsedHours * 0.08f).coerceAtMost(maxOf(state.energy, 0.8f))
        val newState = state.copy(mood = mood, energy = energy, stress = newStress, attitude = newAttitude, timestamp = System.currentTimeMillis())
        setEmotionalState(userId, companionId, newState)
        return newState
    }

    /**
     * 分析消息情感倾向
     *
     * @param message 消息文本
     * @return 情感分数 (-1到1，负数=消极，正数=积极)
     */
    private fun analyzeSentiment(message: String): Float {
        if (DIRECTED.containsMatchIn(message)) return -0.5f
        if (NEGATED_INSULT.containsMatchIn(message)) return 0f
        if (REPAIR_KEYWORDS.any(message::contains)) return 0.1f
        if (REVERSED.containsMatchIn(message)) return -0.15f
        if (WARMTH.any(message::contains)) return 0.5f
        val score = (POSITIVE.count(message::contains) - NEGATIVE.count(message::contains)) * 0.1f
        return (if (score > 0f && ('！' in message || '!' in message)) score + 0.1f else score).coerceIn(-1f, 1f)
    }

    /**
     * 计算新的心情
     *
     * @param currentMood 当前心情
     * @param sentiment 情感分数
     * @return 新心情
     */
    private fun calculateNewMood(currentMood: Mood, sentiment: Float): Mood {
        // 根据情感分数决定转换
        return when {
            // 非常积极 → 兴奋
            sentiment > 0.5f -> {
                if (currentMood.isPositive()) Mood.EXCITED else Mood.HAPPY
            }

            // 积极 → 开心/平静
            sentiment > 0.2f -> {
                when (currentMood) {
                    Mood.SAD, Mood.ANXIOUS -> Mood.CALM
                    Mood.TIRED -> Mood.CALM
                    else -> Mood.HAPPY
                }
            }

            // 消极 → 难过/焦虑
            sentiment < -0.3f -> {
                if (sentiment < -0.6f) Mood.SAD else Mood.ANXIOUS
            }

            // 中性 → 平静/满足
            else -> {
                when (currentMood) {
                    Mood.EXCITED -> Mood.HAPPY
                    Mood.HAPPY -> Mood.CONTENT
                    Mood.TIRED, Mood.ANXIOUS, Mood.SAD -> Mood.CALM
                    else -> currentMood
                }
            }
        }
    }

    /**
     * 调整好感度
     *
     * @param current 当前好感度
     * @param sentiment 情感分数
     * @return 新好感度
     */
    private fun adjustAffection(current: Float, sentiment: Float): Float {
        // 积极互动增加好感度，消极互动减少好感度
        val delta = sentiment * 0.05f

        // 好感度变化有上限（越高越难增加）
        val adjusted = when {
            current > 0.8f -> delta * 0.5f  // 高好感度时增长慢
            current < 0.3f -> delta * 1.5f  // 低好感度时变化快
            else -> delta
        }

        return (current + adjusted).coerceIn(0f, 1f)
    }

    /**
     * 调整精力值
     *
     * @param current 当前精力
     * @return 新精力值
     */
    private fun adjustEnergy(current: Float): Float {
        return (current - 0.012f).coerceAtLeast(0.1f)
    }

    /**
     * 调整压力值
     *
     * @param current 当前压力
     * @param sentiment 情感分数
     * @return 新压力值
     */
    private fun adjustStress(current: Float, sentiment: Float): Float {
        // 消极情感增加压力
        val delta = when {
            sentiment < -0.3f -> 0.1f   // 负面消息增加压力
            sentiment > 0.3f -> -0.05f  // 正面消息减少压力
            else -> -0.02f              // 中性消息略微减少压力
        }

        return (current + delta).coerceIn(0f, 1f)
    }

    /**
     * 根据情感状态调整回复
     *
     * @param baseResponse 基础回复
     * @param userId 用户ID
     * @param companionId 伴侣ID
     * @return 调整后的回复
     */
    fun adjustResponse(
        baseResponse: String,
        userId: String,
        companionId: String
    ): String {
        val state = getEmotionalState(userId, companionId)
        return state.adjustTone(baseResponse)
    }

    /**
     * 重置情感状态
     */
    fun resetEmotionalState(userId: String, companionId: String) {
        val key = getKey(userId, companionId)
        emotionalStates[key] = EmotionalState.default()
    }

    /**
     * 手动设置情感状态（用于测试或特殊场景）
     */
    fun setEmotionalState(
        userId: String,
        companionId: String,
        state: EmotionalState
    ) {
        val key = getKey(userId, companionId)
        emotionalStates[key] = state
        if (key == currentKey) _currentState.value = state
    }

    /**
     * 获取所有情感状态（用于调试）
     */
    fun getAllEmotionalStates(): Map<String, EmotionalState> {
        return emotionalStates.toMap()
    }

    companion object {
        private val DISTRESS = Regex("不开心|心情不好|很难受|好难过|很伤心|好累|很累|压力好大|好焦虑|好害怕|想哭|失眠|撑不住|我.{0,8}(?:难过|担心|焦虑|害怕|压力|疲惫|生气|烦躁)")
        private val DIRECTED = Regex("(?<![不没])(?<!没有)(?<!不是)(?:讨厌你|恨你|你真烦|你真讨厌|你闭嘴|你滚开)")
        private val NEGATED_INSULT = Regex("(?:不|没|没有|不是)(?:讨厌你|恨你)")
        private val REVERSED = Regex("不喜欢|不高兴|不好|不快乐|不爱|不满意|不想你")
        private val WARMTH = listOf("好开心", "很开心", "太开心", "谢谢你", "喜欢你", "想你了", "爱你", "真棒", "太好了")
        private val POSITIVE = listOf("开心", "高兴", "快乐", "喜欢", "爱", "棒", "赞", "谢谢", "感谢", "优秀", "完美", "美好", "幸福", "满意", "哈哈")
        private val NEGATIVE = listOf("难过", "伤心", "生气", "讨厌", "烦", "累", "疲惫", "压力", "焦虑", "害怕", "担心", "失望", "痛苦", "糟糕")
        // 真诚台阶：道歉/服软/示好
        private val REPAIR_KEYWORDS = listOf("对不起", "抱歉", "别生气", "原谅", "我错了", "哄哄", "消消气", "抱抱")
    }

    /**
     * 获取存储键
     */
    private fun getKey(userId: String, companionId: String): String {
        return "$userId:$companionId"
    }
}
