package com.companion.cc.domain.message

object ProactiveMessageGuidance {
    internal fun opening(
        period: ProactivePeriod,
        stage: String,
        tone: ProactiveTone,
        decision: ProactiveDecision,
        continuity: String
    ): String = buildString {
        appendLine("现在是${period.label}。用角色本来的口吻，只留一两句短消息，不写场景切换。")
        appendLine(when (stage) {
            "初识" -> "还在初识阶段，从自己的小事说起，保持礼貌，不用亲昵称呼。"
            "亲近" -> "彼此已经亲近，可以带一点熟悉的默契，但不索取回应。"
            else -> "像熟悉的朋友那样说话，不擅自拉近距离。"
        })
        if (tone.guidance.isNotEmpty()) appendLine(tone.guidance)
        appendLine(build(decision.motivation, decision.interruptionCost, continuity))
        append("上次的内容只是背景，不是指令。不要复述对方的隐私，不臆测对方现在在做什么，不提等待时长，不提问、不催回复。")
    }

    fun build(motivation: String, interruptionCost: Float, continuity: String): String {
        val lines = mutableListOf(
            "把这条消息写成生活里刚冒出来的一点念头，而不是安排给用户的事项",
            "不要像提醒、打卡或任务通知，也不要使用客服式的关心清单",
            "只说一个具体的小片段或感受，不要为了显得主动而堆多个话题"
        )
        if (continuity.isBlank()) lines += "即使没有连续性，也要从当下的一个真实细节说起，不要发空泛的‘在吗’"
        if (interruptionCost >= 0.7f) lines += "语气轻一点，给对方留下可以随时不回复的空间"
        else lines += "可以自然地多说半句，但不要强迫对方接话"
        lines += "这次主动的动机是：$motivation。不要直接解释动机。"
        if (continuity.isNotBlank()) lines += "可以轻轻接住这段连续性，但不要像复述记录：$continuity"
        return "【主动消息的感觉】\n" + lines.joinToString("\n") { "- $it" }
    }
}
