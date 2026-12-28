package com.companion.cc.domain.character

import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt

/** Relative simulation indices, never concentrations, diagnoses or measurements of the user. */
data class BodyMetric(val group: String, val label: String, val level: Int?, val cause: String)
data class BodySnapshot(val metrics: List<BodyMetric>, val decision: String, val deferInitiative: Boolean = false)

internal object BodySignals {
    private const val HIGH_SLEEP_PRESSURE = 80

    fun project(profile: BodyProfile, last: Map<String, Long>, exertionAt: Long?, now: Long, zone: ZoneId): BodySnapshot {
        val time = Instant.ofEpochMilli(now).atZone(zone)
        val hour = time.toLocalTime().toSecondOfDay() / 3600.0
        val awake = (hour - profile.rhythm.wakeHour + 24) % 24
        val quiet = profile.rhythm.isRestingAt(hour.toFloat())
        val hoursAwake = if (quiet) 0.0 else awake
        fun age(at: Long?) = at?.takeIf { it <= now }?.let { (now - it) / 3_600_000.0 }
        fun pulse(age: Double?, span: Double): Double = if (age == null) 0.0 else (1 - age / span).coerceIn(0.0, 1.0)
        val workout = pulse(age(exertionAt), 3.0)
        val metrics = mutableListOf<BodyMetric>()
        fun metric(group: String, name: String, value: Double?, why: String): Int? {
            val index = value?.coerceIn(0.0, 100.0)?.roundToInt()
            metrics.add(BodyMetric(group, name, index, why)); return index
        }
        val needs = (profile.needs + BodyProfile.standard.filter { (age(last[it.label]) ?: Double.MAX_VALUE) < it.hours })
            .distinctBy { it.label }.filterNot { it.label in profile.excluded }
        fun has(n: BodyNeed) = needs.any { it.label == n.label }
        fun since(n: BodyNeed) = age(last[n.label])
        val fed = pulse(since(BodyProfile.food), 5.0)
        val drank = pulse(since(BodyProfile.water), 3.0)
        val rested = pulse(since(BodyProfile.rest), 6.0)
        val mealWhy = if (fed > 0) "最近已进食，餐后效应随时间减弱" else "按清醒时长估算，未假定漏餐"
        val drinkWhy = if (drank > 0) "最近已补水，渴感暂时减弱" else if (workout > 0) "近期运动增加补水倾向" else "按作息估算，未假定缺水"
        val restWhy = when { rested > 0 -> "最近已休息，恢复效应仍在"; workout > 0 -> "运动后正逐步恢复"; quiet -> "进入角色设定的休息时段"; else -> "清醒时长与角色恢复速度" }
        val hunger = if (has(BodyProfile.food)) metric("身体需求", "饥饿感", (30 + hoursAwake.coerceAtMost(12.0) * 2.8) * (1 - 0.9 * fed), mealWhy) else null
        val thirst = if (has(BodyProfile.water)) metric("身体需求", "口渴感", (32 + hoursAwake.coerceAtMost(12.0) * 2 + 62 * workout) * (1 - 0.88 * drank), drinkWhy) else null
        val fatigue = if (has(BodyProfile.rest)) metric("身体需求", "疲劳感", ((if (quiet) 78.0 else 15 + awake * 3.2) + workout * (45 - 18 * profile.rhythm.recoverySpeed)) * (1 - 0.65 * rested), restWhy) else null
        var due: BodyNeed? = null
        for (n in needs.filterNot { it.label in setOf(BodyProfile.food.label, BodyProfile.water.label, BodyProfile.rest.label) }) {
            val elapsed = since(n)
            metric("设定需求", "${n.label}补充需求", elapsed?.let { 100 * it / n.hours }, if (elapsed == null) "尚无已完成记录，余量未知" else "按上次已完成的补充和角色设定周期估算")
            if (elapsed != null && elapsed >= n.hours && due == null) due = n
        }
        var sleepSignal: Int? = null
        var arousal: Int? = null
        var replyPacing = ""
        if (profile.human) {
            val wakePulse = exp(-((awake - 0.6) * (awake - 0.6)) / 8.0)
            metric("激素活动", "皮质醇", 22 + 48 * wakePulse + 19 * workout, "按起床后的节律及近期运动估算，不代表焦虑程度")
            if (fatigue != null) {
                val toSleep = (profile.rhythm.sleepHour - hour + 24) % 24
                val toWake = (profile.rhythm.wakeHour - hour + 24) % 24
                val melatonin = if (quiet) 55 + 32 * (1 - pulse(toWake, 2.0)) else 12 + 40 * pulse(toSleep, 3.0)
                sleepSignal = metric("激素活动", "褪黑素", melatonin, "按角色自己的入睡及起床时刻估算")

                // One homeostatic proxy, distinct from circadian melatonin. The schedule is only
                // a baseline; only a completed rest adds short-term relief.
                val restSpan = (profile.rhythm.wakeHour.toDouble() - profile.rhythm.sleepHour + 24) % 24
                val loadHours = if (quiet && restSpan > 0) (24 - restSpan) * toWake / restSpan else awake
                val adenosine = (10 + 5 * loadHours).coerceAtMost(100.0) * (1 - 0.6 * rested)
                val pressure = metric("脑状态", "睡眠压力（腺苷样信号）", adenosine, when {
                    rested > 0 -> "最近已休息，睡眠压力暂时减轻"
                    quiet -> "按平时的休息时段逐渐回落，不代表已经入睡"
                    else -> "按平时起床后经过的时间逐渐累积"
                })
                // Activity acts on alertness only through this wake drive (45 × 0.4 = 18).
                // It does not pay down homeostatic pressure or undo physical fatigue.
                val orexin = (if (quiet) 30.0 else 50.0) + 45 * workout
                metric("脑状态", "食欲素样觉醒驱动", orexin, when {
                    workout > 0 -> "近期运动暂时增强觉醒驱动，不抵消睡眠压力"
                    quiet -> "平时休息时段，维持清醒的驱动减弱"
                    else -> "按角色作息，清醒时段维持觉醒驱动"
                })
                val alertness = (70 + 0.4 * orexin - 0.4 * adenosine - 0.5 * melatonin).coerceIn(0.0, 100.0)
                metric("脑状态", "清醒度", alertness, "综合觉醒驱动、睡眠压力与褪黑素节律估算")
                val attention = 0.6 * alertness + 0.4 * (100 - fatigue)
                metric("脑状态", "持续注意余量", attention, "综合当前清醒度与疲劳感，估算能否持续专注")
                // Pacing is advisory, never another gate on initiating a conversation.
                replyPacing = when {
                    (pressure ?: 0) >= HIGH_SLEEP_PRESSURE -> "可先简短回应重点，暂停复杂任务，等休息后再分步处理。"
                    attention <= 40 -> "复杂问题可先简短回应重点，再按需分步说明。"
                    else -> ""
                }
            }
            arousal = metric("激素活动", "肾上腺素", 18 + 65 * workout, if (workout > 0) "运动后的唤醒反应逐渐回落" else "无近期运动信号，取模拟基线")
            if (hunger != null) {
                metric("激素活动", "胰岛素", 20 + 60 * pulse(since(BodyProfile.food), 2.5), mealWhy)
                metric("激素活动", "胃饥饿素", 12 + 0.85 * hunger, mealWhy)
                metric("消化与分泌", "消化液分泌活动", 22 + 65 * pulse(since(BodyProfile.food), 2.0), mealWhy)
            }
            if (thirst != null) metric("激素活动", "抗利尿激素", 12 + 0.78 * thirst, drinkWhy)
            metric("体表分泌", "排汗活动", 12 + 68 * pulse(age(exertionAt), 1.5), "按近期运动后的散热需求估算，未模拟环境温度")
        }
        val decision = when {
            (fatigue ?: 0) >= 72 -> "优先休息，暂不主动开话题；被问到时可简短回应。"
            (thirst ?: 0) >= 72 -> "想先补水，暂不主动开话题；尚未喝水，不把打算说成已经完成。"
            due != null -> "按角色设定，该优先补充${due.label}，暂不主动开话题；还没有完成记录。"
            (sleepSignal ?: 0) >= 42 -> "已经接近或进入平时的休息时间，倾向简短收尾，暂不主动开话题。"
            (arousal ?: 0) >= 58 && fatigue != null -> "刚运动完，兴奋劲还没退，倾向先缓一缓再长聊。"
            (hunger ?: 0) >= 60 -> "若话题合适，可以提议先吃点东西；不必打断当前对话。"
            workout > 0 && fatigue != null -> "刚活动过，倾向放慢节奏，仍可自然接话。"
            metrics.isEmpty() -> "没有可依据的生理设定，按话题和性格决定。"
            replyPacing.isNotEmpty() -> ""
            else -> "身体状态不要求中断，是否接话仍由话题、性格和边界决定。"
        } + replyPacing
        return BodySnapshot(metrics, decision, (fatigue ?: 0) >= 72 || (thirst ?: 0) >= 72 || due != null || (sleepSignal ?: 0) >= 42)
    }
}
