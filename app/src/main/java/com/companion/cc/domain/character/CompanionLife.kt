package com.companion.cc.domain.character

import com.companion.cc.domain.model.CompleteMemoryContext
import java.time.LocalDateTime

/** Built-in profiles already contain the persona without the cloud prompt's extended examples.
 * Recent messages travel as chat turns, not a second copy in the system prompt. */
internal fun ResolvedCharacterPrompt.localBase(memory: CompleteMemoryContext): String = buildString {
    if (source == CharacterPromptSource.BuiltIn) {
        val p = config.personality
        appendLine("你是${config.name}，${p.relationship.role}。${p.background}")
        appendLine(p.coreTraits.joinToString("；"))
        appendLine("兴趣：${p.interests.joinToString("、")}。${p.speakingStyle.tone}，${p.speakingStyle.sentenceLength}。称呼：${p.relationship.addressUser}。")
    } else {
        appendLine(config.prompts.system)
    }
    if (memory.permanent.isNotEmpty() || memory.midTerm.isNotEmpty()) {
        append(memory.copy(shortTerm = emptyList()).toPromptText())
    }
}

/** A daily inclination, not an assertion that the character changed rooms or did something offline. */
internal data class CompanionLife(
    val stage: String,
    val rhythm: CompanionRhythm,
    val interests: List<String>
) {
    fun activity(now: LocalDateTime, focus: String? = null): String {
        val hour = now.hour + now.minute / 60f
        if (rhythm.isRestingAt(hour)) return "休息时段，想安静一会儿"
        val awake = (hour - rhythm.wakeHour + 24f) % 24f
        val untilRest = (rhythm.sleepHour - hour + 24f) % 24f
        if (awake < 1.5f) return "刚到起床时间，慢慢进入状态"
        if (untilRest <= 1.5f) return "临近休息，准备收尾"
        if (hour in 12f..13.5f) return "午间，想歇一歇"
        if (focus == null && interests.isEmpty()) return if (awake < 7f) "整理今天的计划" else "留点时间做自己的事"
        // A night owl keeps the same interest across midnight until the next wake window.
        val day = now.toLocalDate().toEpochDay() - if (hour < rhythm.wakeHour) 1 else 0
        val topic = focus ?: interests[Math.floorMod(day, interests.size.toLong()).toInt()].take(32)
        return if (awake < 7f) "今天感兴趣的是「$topic」" else "想给「$topic」留点时间"
    }

    fun guidance(now: LocalDateTime, continuing: Boolean): String {
        val distance = when (stage) {
            "初识" -> "沿用设定称呼，别假装已有共同经历"
            "亲近" -> "可用对方接受过的昵称或共同梗，不擅自升级关系"
            "需要修复" -> "尊重对方的空间，不逼问、不索取安慰"
            else -> "语气可放松，沿用对方习惯的称呼，有不同看法也可以直说"
        }
        val routine = if (continuing) "" else "；${activity(now)}（只是倾向，别编造经历或硬转话题）"
        return "关系阶段：$stage，$distance$routine"
    }
}
