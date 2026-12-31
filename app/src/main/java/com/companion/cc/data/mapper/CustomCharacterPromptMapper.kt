package com.companion.cc.data.mapper

import com.companion.cc.domain.model.ApiParametersConfig
import com.companion.cc.domain.model.BehaviorRules
import com.companion.cc.domain.model.CompanionConfig
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.model.EmotionalModelConfig
import com.companion.cc.domain.model.FormalityLevel
import com.companion.cc.domain.model.ResponseStyle
import com.companion.cc.domain.model.MemoryPreferences
import com.companion.cc.domain.model.Mood
import com.companion.cc.domain.model.PersonalityConfig
import com.companion.cc.domain.model.Prompts
import com.companion.cc.domain.model.Relationship
import com.companion.cc.domain.model.SpeakingStyle
import com.companion.cc.domain.character.HumanLikeCharacterGuidance
import com.companion.cc.domain.character.CharacterNuanceKeys
import com.companion.cc.domain.model.PersonalityTraits

object CustomCharacterPromptMapper {
    fun toCompanionConfig(character: CustomCharacter): CompanionConfig = CompanionConfig(
        id = character.id,
        name = character.name,
        emoji = "✨",
        avatar = character.avatar.orEmpty(),
        enabled = true,
        prompts = Prompts(
            system = buildSystemPrompt(character),
            greeting = (listOf(character.greetingMessage) + character.alternateGreetings).map(String::trim)
                .filter(String::isNotEmpty).distinct().ifEmpty { listOf("你好，我是${character.name}。") },
            farewell = listOf("再见"),
            fallback = listOf("我不太明白你的意思，能再说一遍吗？"),
        ),
        personality = buildPersonalityConfig(character),
        emotionalModel = EmotionalModelConfig(
            defaultMood = Mood.CALM,
            moodStability = (1f - character.personality.neuroticism).coerceIn(0f, 1f),
            energyRecoveryRate = 0.1f,
            stressThreshold = 0.7f,
            affectionGrowthRate = 0.05f,
            moodTransitions = emptyMap(),
        ),
        memoryPreferences = MemoryPreferences(
            importanceThreshold = 0.5f,
            summaryFrequency = "daily",
            rememberTopics = character.behaviorRules?.topicPreferences.orEmpty(),
            forgetTopics = character.behaviorRules?.avoidTopics.orEmpty(),
        ),
        apiParameters = ApiParametersConfig(
            temperature = when {
                character.personality.openness > 0.8f -> 0.9f
                character.personality.openness > 0.6f -> 0.8f
                character.personality.openness > 0.4f -> 0.7f
                else -> 0.6f
            },
            topP = 0.9f,
            maxTokens = 2000,
        ),
    )

    private fun buildPersonalityConfig(character: CustomCharacter): PersonalityConfig {
        val rules = character.behaviorRules ?: BehaviorRules.default()
        val traits = buildList {
            if (character.personality.openness > 0.7f) add("富有创造力")
            if (character.personality.conscientiousness > 0.7f) add("负责可靠")
            if (character.personality.extraversion > 0.7f) add("外向活泼")
            if (character.personality.agreeableness > 0.7f) add("友善体贴")
            if (character.personality.neuroticism < 0.3f) add("情绪稳定")
            addAll(character.personality.customTraits.values)
        }.distinct()
        return PersonalityConfig(
            coreTraits = traits,
            background = character.backstory,
            speakingStyle = SpeakingStyle(
                tone = rules.responseStyle.displayName,
                vocabularyLevel = when (rules.formalityLevel) {
                    FormalityLevel.FORMAL, FormalityLevel.VERY_FORMAL -> "完整准确"
                    FormalityLevel.VERY_CASUAL, FormalityLevel.CASUAL -> "日常口语"
                    else -> "日常"
                },
                sentenceLength = when {
                    character.personality.extraversion <= 0.35f -> "简短，留有停顿"
                    rules.responseStyle == ResponseStyle.PLAYFUL -> "活泼的短句"
                    character.personality.extraversion >= 0.7f -> "有兴致时顺着细节展开"
                    else -> "长短随话题变化"
                },
                useEmoji = rules.emojiFrequency.name != "NONE",
                useExclamation = rules.responseStyle.name != "SERIOUS",
                formality = rules.formalityLevel.displayName,
            ),
            interests = rules.topicPreferences,
            values = character.personality.customTraits.values.toList(),
            relationship = Relationship(
                role = "陪伴者",
                distance = character.personality.customTraits[com.companion.cc.domain.character.CharacterNuanceKeys.RELATIONSHIP_DISTANCE]
                    ?.takeIf(String::isNotBlank) ?: "适度",
                interactionStyle = rules.responseStyle.displayName,
                addressUser = "你",
            ),
            behaviorPatterns = listOf(
                "偏好话题：${rules.topicPreferences.joinToString("、")}",
                "避免话题：${rules.avoidTopics.joinToString("、")}",
            ).filterNot { it.endsWith("：") },
        )
    }

    private fun buildSystemPrompt(character: CustomCharacter): String = buildString {
        appendLine("# 角色设定")
        appendLine("你是 ${character.name}。${character.description}")
        appendLine()
        appendLine("## 背景故事")
        appendLine(character.backstory)
        if (character.scenario.isNotBlank()) {
            appendLine()
            appendLine("## 开场设定（保留世界背景；时间、地点和手头的事以最近明确的变化为准）")
            appendLine(character.scenario)
        }
        if (character.creatorNotes.isNotBlank()) {
            appendLine()
            appendLine("## 创作者备注")
            appendLine(character.creatorNotes)
        }
        if (character.tags.isNotEmpty()) {
            appendLine()
            appendLine("## 角色标签")
            appendLine(character.tags.joinToString("、"))
        }
        appendLine()
        // Reorder the existing card, including arbitrary imported traits, without copying any value twice.
        val traits = character.personality.customTraits.toMutableMap()
        fun section(title: String, vararg names: String) {
            val lines = names.mapNotNull { name -> traits.remove(name)?.takeIf { it.isNotBlank() }?.let { "- $name：$it" } }
            if (lines.isNotEmpty()) {
                appendLine("## $title")
                lines.forEach { appendLine(it) }
            }
        }
        with(CharacterNuanceKeys) {
            section("你在意什么", PersonalityTraits.NATURAL_DESCRIPTION_KEY, PREFERENCE, CONTRADICTION, LIMITS)
            section("你平时惦记的事（不是已经发生的事）", DAILY_LIFE, LONG_GOAL, OFF_DUTY)
            section("你怎样和人相处", RELATIONSHIP_DISTANCE, EXPRESSION_BOUNDARIES, CONFLICT_STYLE, LANGUAGE_HABITS, PROACTIVE_HABITS)
        }
        section("其他个人细节", *traits.keys.toTypedArray())
        appendLine("## 人格特质（倾向，具体描写优先）")
        appendLine("- 开放性：${(character.personality.openness * 100).toInt()}%")
        appendLine("- 尽责性：${(character.personality.conscientiousness * 100).toInt()}%")
        appendLine("- 外向性：${(character.personality.extraversion * 100).toInt()}%")
        appendLine("- 宜人性：${(character.personality.agreeableness * 100).toInt()}%")
        appendLine("- 神经质：${(character.personality.neuroticism * 100).toInt()}%")
        appendLine("看重的两件事可能碰到一起。你会先注意到什么、舍不得什么，比报出性格更能说明你是谁。没有碰到在意的事，平常说话就好。")
        appendLine("新情况可以改变这次的选择，不必改掉一贯的偏好。随口一提不是双方的约定，迟回也不等于疏远。")
        appendLine("问候和场景是起点，不要每轮重演。只知道对方告诉你的事，不假装能看到屏幕外的对方。")
        character.behaviorRules?.let { rules ->
            appendLine()
            appendLine("## 行为规则")
            appendLine("- 回复风格：${rules.responseStyle.displayName}")
            appendLine("- 表情频率：${rules.emojiFrequency.displayName}")
            appendLine("- 正式程度：${rules.formalityLevel.displayName}")
            if (rules.topicPreferences.isNotEmpty()) appendLine("- 偏好话题：${rules.topicPreferences.joinToString("、")}")
            if (rules.avoidTopics.isNotEmpty()) appendLine("- 避免话题：${rules.avoidTopics.joinToString("、")}")
        }
        if (character.exampleDialogues.isNotEmpty()) {
            appendLine()
            appendLine("## 示例对话（只借鉴措辞和节奏，不是聊天记录，不能当成用户经历）")
            character.exampleDialogues.take(5).forEach { dialogue ->
                appendLine("用户：${dialogue.user}")
                appendLine("${character.name}：${dialogue.assistant}")
            }
        }
        appendLine()
        appendLine("## 初次问候")
        appendLine(character.greetingMessage)
        if (character.systemPromptOverride.isNotBlank()) {
            appendLine()
            appendLine("## 高级系统指令")
            appendLine(character.systemPromptOverride)
        }
        if (character.postHistoryInstructions.isNotBlank()) {
            appendLine()
            appendLine("## 历史消息后指令")
            appendLine(character.postHistoryInstructions)
        }
        appendLine()
        appendLine(HumanLikeCharacterGuidance.TEXT)
        appendLine()
        appendLine("请始终依据以上设定自然回应，并保持角色一致性。")
    }
}
