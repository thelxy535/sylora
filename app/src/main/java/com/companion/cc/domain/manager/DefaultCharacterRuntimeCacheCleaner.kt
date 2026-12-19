package com.companion.cc.domain.manager

import com.companion.cc.domain.character.CharacterRuntimeCacheCleaner
import com.companion.cc.domain.character.CharacterSessionCaches
import javax.inject.Inject
import javax.inject.Singleton

/** Drops process-local persona and memory caches after a character is deleted. */
@Singleton
class DefaultCharacterRuntimeCacheCleaner @Inject constructor(
    private val personalityManager: PersonalityManager,
    private val memoryLayerManager: MemoryLayerManager,
    private val vectorMemoryManager: VectorMemoryManager
) : CharacterRuntimeCacheCleaner {
    override suspend fun invalidate(userId: String, characterId: String) {
        personalityManager.removeResolvedConfig(characterId)
        memoryLayerManager.invalidateCharacter(userId, characterId)
        vectorMemoryManager.clear(userId, characterId)
        CharacterSessionCaches.clearForCharacter(userId, characterId)
    }
}