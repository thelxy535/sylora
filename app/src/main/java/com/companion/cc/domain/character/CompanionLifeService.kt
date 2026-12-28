package com.companion.cc.domain.character

import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.repository.CustomCharacterRepository
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/** Read on page entry/resume; never starts a worker, changes a relationship or calls a model. */
class CompanionLifeService @Inject constructor(
    private val identity: CurrentUserProvider,
    private val characters: CustomCharacterRepository,
    private val resolver: CharacterPromptResolver,
    private val states: InnerStateRepository,
    private val archive: LifeArchive? = null
) {
    suspend fun summary(
        userId: String,
        characterId: String,
        now: LocalDateTime = LocalDateTime.now()
    ): CompanionLifeSummary? {
        if (userId.isBlank() || characterId.isBlank() || activeUser() != userId) return null
        val custom = characters.getCharacterByIdForUser(characterId, userId)
        val interests = custom?.lifeInterests() ?: try {
            val resolved = resolver.resolve(characterId)
            if (resolved.source != CharacterPromptSource.BuiltIn) return null
            resolved.config.personality.interests
        } catch (_: UnknownCharacterException) {
            return null
        }
        val state = states.load(userId, characterId)
        if (activeUser() != userId) return null
        val life = CompanionLife(state.relationshipStage, custom?.rhythm ?: CompanionRhythmDefaults.forCharacter(characterId), interests)
        val elapsed = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - state.lastInteractionAt
        val summary = archive?.summary(userId, characterId, life, now, state, elapsed)
            ?: return CompanionTimeline.project(characterId, life, now, state, elapsed)
        return summary.takeIf { activeUser() == userId }
    }

    private suspend fun activeUser() = try {
        identity.requireUserId()
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalStateException) {
        null
    }
}
