package com.companion.cc.domain.character

import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.EmotionalState
import com.companion.cc.domain.model.Mood

/** Shared by rehearsal and saved one-to-one chat. Only the latter supplies persisted memories. */
internal object CustomCharacterTurnGuidance {
    const val HEADER = "【这一轮怎么接话】"

    fun askedQuestion(reply: String): Boolean = reply.any { it == '？' || it == '?' }

    fun build(
        card: CustomCharacter,
        state: InnerState,
        emotion: EmotionalState,
        query: String,
        temperament: TemperamentProfile,
        continuing: Boolean,
        focus: PersonalLife.Focus,
        rhythmCue: String,
        busy: Boolean = false
    ): String = buildString {
        SpeechMannerGuidance.build(card.personality, card.behaviorRules ?: BehaviorRules.default(), card.exampleDialogues)
            .takeIf(String::isNotBlank)?.let { appendLine(it) }
        if (focus.keepScene && !busy) appendLine(ActionStyleGuidance.build(temperament, state.copy(recentAction = "")).trim())
        if (!focus.holdQuestions) appendLine(NaturalConversationGuidance.build(query, temperament, emotion))
        appendLine(HEADER)
        appendLine(focus.text.ifBlank {
            "先接住眼前具体的事，可以有自己的反应；用不着展示整张角色卡，也不例行反问。"
        })
        if (focus.keepScene && continuing && !busy) {
            val scene = state.effectiveSceneState()
            val details = listOf(state.scene, scene.location, scene.room, scene.posture, scene.clothing,
                scene.heldItem, scene.activity.ifBlank { state.currentActivity })
                .filter(String::isNotBlank).distinct()
            if (details.isNotEmpty()) appendLine("沿用刚才的场景：${details.joinToString("、")}。只在相关时带到，不当作报幕。")
            if (state.recentAction.isNotBlank()) appendLine("上一条动作（不重复）：${state.recentAction}")
        }
        if (focus.keepScene && state.relationshipStage == "初识") appendLine("还在认识对方，不凭空添共同经历。")
        if (focus.allowTone) {
            val tone = when {
                emotion.attitude.isUpsetOrCold() || (continuing && state.relationshipStage == "需要修复") ->
                    "还有一点别扭，可以留点距离，但仍接眼前的话；有了台阶也可以慢慢缓下来。"
                state.energy <= .35f || state.socialBattery < .25f || emotion.mood == Mood.TIRED ->
                    "想少说一点，话短些也自然，不必解释。"
                emotion.mood == Mood.ANXIOUS || emotion.mood == Mood.SAD || emotion.stress >= .6f ->
                    "措辞可以松一点，不必强打精神，也别等着对方来安慰。"
                emotion.mood == Mood.EXCITED -> "眼前这件事真勾起兴致时，可以多说一点。"
                else -> ""
            }
            if (tone.isNotEmpty()) appendLine(tone)
            else if (!busy && rhythmCue.isNotBlank()) appendLine("作息倾向：$rhythmCue。只在相关时流露，不据此换场。")
        }
    }.trimEnd()
}
