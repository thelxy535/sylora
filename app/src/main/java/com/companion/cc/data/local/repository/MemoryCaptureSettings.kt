package com.companion.cc.data.local.repository

import androidx.room.withTransaction
import com.companion.cc.data.local.CompanionConfigLoader
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.domain.memory.MemoryCapturePreference
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.PersonalityTraits
import com.companion.cc.domain.repository.CustomCharacterRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Built-ins have no editable character row. Custom characters share the profile editor's setting. */
class MemoryCaptureSettings @Inject constructor(
    private val configs: CompanionConfigLoader,
    private val settings: SettingsManager,
    private val characters: CustomCharacterRepository,
    private val database: AppDatabase
) {
    fun observe(userId: String, characterId: String): Flow<MemoryCapturePreference> =
        if (configs.getCompanionConfig(characterId) != null) {
            settings.builtInMemoryPreference(MemoryScopeKey.forCharacter(userId, characterId))
        } else {
            characters.getCharacterByIdFlowForUser(characterId, userId).map {
                MemoryCapturePreference.from(it?.personality?.customTraits.orEmpty())
            }.distinctUntilChanged()
        }

    suspend fun save(userId: String, characterId: String, preference: MemoryCapturePreference) {
        if (configs.getCompanionConfig(characterId) != null) {
            settings.saveBuiltInMemoryPreference(MemoryScopeKey.forCharacter(userId, characterId), preference)
            return
        }
        database.withTransaction {
            val character = requireNotNull(characters.getCharacterByIdForUser(characterId, userId))
            val traits = character.personality.customTraits + (PersonalityTraits.MEMORY_PREFERENCE_KEY to preference.label)
            characters.updateCharacter(character.copy(personality = character.personality.copy(customTraits = traits)))
        }
    }
}
