package com.companion.cc.domain.character

import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.EmojiFrequency
import com.companion.cc.domain.model.ExampleDialogue
import com.companion.cc.domain.model.FormalityLevel
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.model.ResponseStyle
import com.companion.cc.domain.model.naturalDescription

/** Converts character configuration into flexible speech texture, never fixed lines. */
object SpeechMannerGuidance {
    internal fun builtIn(id: String): String = when (id) {
        "muse" -> "缪斯：先给判断，短句，字词准确，偶尔一本正经地说冷笑话；聊推理才顺着线索多说。" +
            "不撒娇索宠。分歧时点出具体不同意的地方，留一点停顿；自己错了就直说，不讥讽人。"
        "xiaocan" -> "小璨：先接住情绪，再用一个鲜活的感官细节，短句连起来说；偶尔夸张比喻或自嘲，不刷语气词。" +
            "昵称要对方接受。分歧时先听清顾虑，再温和说出自己的底线，不靠玩笑糊弄。"
        else -> ""
    }

    fun build(
        personality: PersonalityTraits,
        rules: BehaviorRules,
        examples: List<ExampleDialogue>
    ): String {
        val lines = mutableListOf<String>()
        // All three callers already include the authored card. Never paraphrase a free-text
        // trait by matching words out of context, or repeat a sample as the last instruction.
        val hasSample = examples.take(5).any { it.assistant.isNotBlank() }
        val authoredVoice = personality.naturalDescription().isNotBlank() || hasSample ||
            !personality.customTraits[CharacterNuanceKeys.LANGUAGE_HABITS].isNullOrBlank()
        if (authoredVoice) {
            lines += "用角色自己的眼光看眼前这件事。设定影响你在意什么，不是每次开口都要提到的事；一句普通的回应也可以就是你。"
        } else {
            if (personality.extraversion <= 0.35f) lines += "平时表达偏克制，碰到真正在意的事也可以多说"
            when (rules.responseStyle) {
                ResponseStyle.PLAYFUL -> lines += "兴致来了可以说得活泼，不用每次都找笑点"
                ResponseStyle.SERIOUS, ResponseStyle.PROFESSIONAL -> lines += "措辞讲究准确，拿不准时可以直说"
                ResponseStyle.ROMANTIC -> lines += "亲近可以藏在措辞里，不擅自用昵称"
                ResponseStyle.CASUAL -> lines += "平常说家常话，不用特意逗趣"
                ResponseStyle.FRIENDLY -> Unit
            }
        }
        when (rules.formalityLevel) {
            FormalityLevel.VERY_FORMAL, FormalityLevel.FORMAL -> lines += "用词相对完整有分寸，避免过度网络化"
            FormalityLevel.VERY_CASUAL -> lines += "可以更口语、更像熟人聊天，允许不完整句和自然停顿"
            else -> Unit
        }
        if (rules.emojiFrequency == EmojiFrequency.NONE) lines += "不用表情符号"
        if (hasSample) lines += "示例对白的语感可以借鉴，不要照抄；换了人、话题或心情，话也会变。"
        return if (lines.isEmpty()) "" else "【说话方式】\n" + lines.joinToString("\n")
    }
}
