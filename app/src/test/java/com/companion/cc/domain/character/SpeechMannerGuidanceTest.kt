package com.companion.cc.domain.character

import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.ExampleDialogue
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.model.ResponseStyle
import com.companion.cc.domain.model.EmojiFrequency
import com.companion.cc.domain.model.FormalityLevel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechMannerGuidanceTest {

    @Test
    fun `authored voice overrides generic cadence but preserves explicit emoji boundary`() {
        val guidance = SpeechMannerGuidance.build(
            personality = PersonalityTraits.default().copy(
                extraversion = 0.2f,
                customTraits = mapOf("人格底色" to "并不是慢热，只是不抢话；聊到木工就停不下来")
            ),
            rules = BehaviorRules.default().copy(
                responseStyle = ResponseStyle.SERIOUS,
                emojiFrequency = EmojiFrequency.NONE,
                formalityLevel = FormalityLevel.NEUTRAL
            ),
            examples = emptyList()
        )

        assertFalse(guidance.contains("克制"))
        assertTrue(guidance.contains("不用表情符号"))
        assertFalse(guidance.contains("必须"))
    }

    @Test
    fun `playful character uses examples as a texture rather than a script`() {
        val guidance = SpeechMannerGuidance.build(
            personality = PersonalityTraits.default().copy(extraversion = 0.85f),
            rules = BehaviorRules.default().copy(
                responseStyle = ResponseStyle.PLAYFUL,
                emojiFrequency = EmojiFrequency.HIGH,
                formalityLevel = FormalityLevel.VERY_CASUAL
            ),
            examples = listOf(ExampleDialogue("我累了", "那先靠一会儿嘛～"))
        )

        assertFalse(guidance.contains("那先靠一会儿嘛"))
        assertTrue(guidance.contains("示例对白的语感"))
        assertTrue(guidance.contains("不要照抄"))
    }

    @Test fun `sparse cards keep a soft style without a prescribed conversational sequence`() {
        val p = PersonalityTraits.default().copy(extraversion = .2f)
        val rules = BehaviorRules.default().copy(responseStyle = ResponseStyle.PLAYFUL)
        val fallback = SpeechMannerGuidance.build(p, rules, emptyList())
        assertTrue("克制" in fallback && "活泼" in fallback)
        val friendly = SpeechMannerGuidance.build(p, rules.copy(responseStyle = ResponseStyle.FRIENDLY), emptyList())
        assertFalse("先接住一个具体细节" in friendly)
    }
}
