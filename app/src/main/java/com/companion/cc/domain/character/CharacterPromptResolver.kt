package com.companion.cc.domain.character

import com.companion.cc.domain.model.CompanionConfig
import com.companion.cc.domain.model.CharacterBookEntry

sealed interface CharacterPromptSource {
    data object BuiltIn : CharacterPromptSource
    data object Custom : CharacterPromptSource
}

data class ResolvedCharacterPrompt(
    val config: CompanionConfig,
    val source: CharacterPromptSource = CharacterPromptSource.Custom,
    val rhythm: CompanionRhythm = if (source == CharacterPromptSource.BuiltIn) CompanionRhythmDefaults.forCharacter(config.id) else CompanionRhythm(),
    val cardFacts: List<String> = emptyList(),
    val book: List<CharacterBookEntry> = emptyList()
) {
    internal fun bodyProfile(query: String): BodyProfile {
        val personality = config.personality
        val entries = book.filter { it.enabled && (it.constant || it.keys.any { key -> key.isNotBlank() && query.contains(key, true) }) }
            .map { it.content }
        val facts = buildList {
            if (source == CharacterPromptSource.BuiltIn) add(config.prompts.system)
            add(personality.background)
            addAll(personality.coreTraits.orEmpty())
            addAll(personality.behaviorPatterns.orEmpty())
            addAll(personality.interests.orEmpty())
            addAll(personality.values.orEmpty())
            personality.lifeDetails?.let { life ->
                life.dailyRoutine?.let { add("作息：$it") }
                life.favoriteFood?.let { add("喜欢的食物：$it") }
                life.dislikeFood?.let { add("不喜欢的食物：$it") }
                addAll(life.habits.orEmpty()); addAll(life.secrets.orEmpty()); addAll(life.pastExperience.orEmpty())
            }
            addAll(cardFacts)
            addAll(entries)
        }
        return BodyProfile.from(rhythm, facts, personality.bodyNeeds.orEmpty(), entries)
    }
}

class UnknownCharacterException(val characterId: String) :
    NoSuchElementException("Character not found: $characterId")

interface CharacterPromptResolver {
    suspend fun resolve(characterId: String): ResolvedCharacterPrompt
}
