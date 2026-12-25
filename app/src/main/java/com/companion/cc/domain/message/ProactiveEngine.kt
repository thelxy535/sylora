package com.companion.cc.domain.message

import com.companion.cc.domain.character.TemperamentProfile
import com.companion.cc.domain.character.CompanionRhythm
import com.companion.cc.domain.character.InnerState
import com.companion.cc.domain.model.Attitude
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Mood

/**
 * 主动性引擎（V9PM 第 4 项）。
 *
 * 由"TA 想找你的强度"决定是否主动开口，而不是固定时段随机问候。
 * 输入：粘人度（clinginess）、心情、态度、压力、距离上次聊天时长。
 * 输出：0..1 的主动强度 + 一句话理由（用于 LLM 生成有原因的主动消息）。
 */
data class ProactiveDecision(
    val intensity: Float,
    val shouldReachOut: Boolean,
    val reason: String,
    val shouldHoldBack: Boolean = false,
    /** Human-readable reason that can be passed to the reply generator. */
    val motivation: String = reason,
    /** 0..1 soft concern about interrupting the user. */
    val interruptionCost: Float = 0.5f
)

object ProactiveEngine {

    /** 计算主动强度与触发理由。 */
    fun decide(
        temperament: TemperamentProfile,
        state: EmotionalState,
        sinceLastChatMs: Long,
        nowHour: Double,
        quietHoursStart: Int = 22,
        quietHoursEnd: Int = 8,
        rhythm: CompanionRhythm = CompanionRhythm(),
        innerState: InnerState = InnerState(),
        tone: ProactiveTone = ProactiveTone.NEUTRAL,
        confirmedOccasion: Boolean = false
    ): ProactiveDecision {
        // 1) 粘人度基础需求
        val base = temperament.clinginess

        // 2) 心情修正：开心/兴奋更想分享，低落想被找，平静最低
        val moodBoost = when (state.mood) {
            Mood.EXCITED -> 0.25f
            Mood.HAPPY -> 0.18f
            Mood.CONTENT -> 0.10f
            Mood.SAD -> 0.15f
            Mood.ANXIOUS -> 0.20f
            Mood.CALM -> 0f
            Mood.TIRED -> -0.15f
        }

        // 3) 态度修正：亲昵更容易开口；闹别扭/冷战时想被哄但嘴硬（降低主动）
        val attitudeAdjust = when (state.attitude) {
            Attitude.WARM -> 0.15f
            Attitude.NEUTRAL -> 0f
            Attitude.UPSET -> -0.10f
            Attitude.COLD -> -0.25f
        }

        val elapsed = sinceLastChatMs.coerceAtLeast(0L)
        val newRelationship = innerState.relationshipStage == "初识"
        val needsSpace = innerState.contactPaused || innerState.relationshipStage == "需要修复" || state.attitude.isUpsetOrCold()
        val tooSoon = elapsed < maxOf(tone.waitHours, if (newRelationship) 12 else 2) * HOUR_MS
        val inQuietHours = rhythm.isRestingAt(nowHour.toFloat()) || isInQuietHours(nowHour, quietHoursStart, quietHoursEnd)
        val relationship = when {
            newRelationship -> -0.12f
            needsSpace -> -0.25f
            innerState.relationshipStage == "亲近" -> 0.07f
            else -> 0f
        } + (state.affection - 0.5f) * 0.12f
        val socialImpulse = (temperament.shareImpulse - temperament.interruptionCost) * 0.2f +
            (innerState.shareImpulse - innerState.hesitation) * 0.15f
        val recency = (elapsed / (72f * HOUR_MS)).coerceAtMost(1f) * 0.2f
        val recent = elapsed < 48 * HOUR_MS
        val unfinished = recent && innerState.unfinishedThought.isNotBlank() &&
            !innerState.unfinishedThought.trimEnd().endsInQuestion()
        val interaction = when {
            !recent -> 0f
            tone == ProactiveTone.GENTLE || tone == ProactiveTone.BUSY || tone == ProactiveTone.REST -> -0.08f
            unfinished -> 0.1f
            tone == ProactiveTone.WARM -> 0.06f
            else -> 0f
        }
        // An hour around waking/bedtime is quieter, including for overnight schedules.
        val windingDown = (rhythm.sleepHour - nowHour + 24) % 24 < 1
        val waking = (nowHour - rhythm.wakeHour + 24) % 24 < 1
        val fatigue = (0.45f - minOf(innerState.energy, state.energy)).coerceAtLeast(0f) * 0.3f +
            innerState.sleepDebt * 0.1f + (state.stress - 0.6f).coerceAtLeast(0f) * 0.2f +
            if (waking || windingDown) 0.12f else 0f
        val occasion = if (confirmedOccasion) 0.15f else 0f
        val intensity = (base + moodBoost + attitudeAdjust + relationship + recency + socialImpulse + interaction + occasion - fatigue)
            .coerceIn(0f, 1f)
        val batteryPenalty = ((rhythm.socialBattery - innerState.socialBattery).coerceAtLeast(0f) * 0.35f)
        val batteryFactor = if (innerState.socialBattery < 0.25f) 0.45f else 1f
        val adjustedIntensity = (intensity * batteryFactor - batteryPenalty).coerceIn(0f, 1f)

        // 打扰成本高的角色需要更强的理由才开口；默认 0.5 → 0.575 门槛。
        val threshold = (0.5f + temperament.interruptionCost.coerceIn(0f, 1f) * 0.15f)
            .coerceIn(0.5f, 0.8f)
        val allowed = !inQuietHours && !tooSoon && !needsSpace
        val shouldHoldBack = needsSpace || allowed && adjustedIntensity < threshold && intensity >= threshold
        val shouldReachOut = allowed && adjustedIntensity >= threshold

        val reason = when {
            !shouldReachOut && inQuietHours -> "现在是休息时段，不想打扰"
            needsSpace -> "先给彼此一点空间，等对方愿意再聊"
            tooSoon -> "还没到适合开口的时候，不打扰"
            shouldHoldBack -> if (innerState.socialBattery < 0.25f) {
                "有点想说，但今天的社交电量不太够，不想打扰"
            } else {
                "有点想开口，但怕打扰你，先忍住了"
            }
            confirmedOccasion -> "今天有对方确认过的安排，轻轻打气，不问结果"
            recent && tone == ProactiveTone.GENTLE -> "想留下一点轻松的陪伴，不问近况"
            newRelationship -> "想从自己的日常里分享一件小事，慢慢熟悉"
            unfinished -> "上次有一点没说完，想接着告诉你"
            state.mood == Mood.EXCITED -> "有点兴奋，想第一时间跟你说"
            state.mood == Mood.SAD -> "有点低落，只想分享一个安静的瞬间"
            state.mood == Mood.ANXIOUS -> "有点不安，想说件让自己安心的小事"
            temperament.shareImpulse >= 0.7f -> "刚想到一件小事，想跟你分享"
            temperament.interruptionCost >= 0.7f -> "想轻轻留一句，不等回应"
            state.attitude == Attitude.WARM -> "想你了，随便聊两句也好"
            else -> "想跟你说说话"
        }

        return ProactiveDecision(
            intensity = adjustedIntensity,
            shouldReachOut = shouldReachOut,
            reason = reason,
            shouldHoldBack = shouldHoldBack,
            motivation = reason,
            interruptionCost = temperament.interruptionCost.coerceIn(0f, 1f)
        )
    }

    internal fun isInQuietHours(hour: Double, start: Int, end: Int): Boolean {
        if (start == end) return false
        return if (start < end) hour >= start && hour < end
        else hour >= start || hour < end
    }
}
