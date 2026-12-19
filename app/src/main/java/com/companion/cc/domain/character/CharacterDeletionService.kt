package com.companion.cc.domain.character

import com.companion.cc.data.local.entity.CharacterCleanupTaskEntity
import com.companion.cc.data.local.entity.CharacterMemoryCapsuleEntity
import com.companion.cc.domain.memory.MemoryCapsuleV2
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.repository.CustomCharacterRepository
import java.util.UUID

fun interface CharacterMemoryCapsuleTokenSource {
    fun generate(): String
}

fun interface CharacterMemoryCapsuleMemoryProvider {
    suspend fun snapshot(userId: String, characterId: String): MemoryCapsuleV2?
}

fun interface CharacterMemoryCapsuleCipher {
    fun encrypt(value: String): String
}

/** Process-local persona/memory caches that must not outlive the deleted character. */
fun interface CharacterRuntimeCacheCleaner {
    suspend fun invalidate(userId: String, characterId: String)

    companion object {
        val NO_OP = object : CharacterRuntimeCacheCleaner {
            override suspend fun invalidate(userId: String, characterId: String) = Unit
        }
    }
}

data class CharacterDeletionResult(
    val capsuleId: String,
    val revivalToken: String
)

interface CharacterDeletionTransaction {
    suspend fun deleteAtomically(
        userId: String,
        characterId: String,
        capsuleFactory: suspend () -> CharacterMemoryCapsuleEntity,
        cleanupTask: CharacterCleanupTaskEntity
    ): Boolean
}

class CharacterDeletionService(
    private val characterRepository: CustomCharacterRepository,
    private val transaction: CharacterDeletionTransaction,
    private val capsuleBuilder: CharacterMemoryCapsuleBuilder,
    private val tokenSource: CharacterMemoryCapsuleTokenSource,
    private val cipher: CharacterMemoryCapsuleCipher,
    private val memorySnapshotProvider: CharacterMemoryCapsuleMemoryProvider =
        CharacterMemoryCapsuleMemoryProvider { _, _ -> null },
    private val cacheCleaner: CharacterRuntimeCacheCleaner = CharacterRuntimeCacheCleaner.NO_OP,
    private val cleanupProcessor: CharacterCleanupProcessor? = null,
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun delete(
        userId: String,
        characterId: String
    ): Result<CharacterDeletionResult> = delete(userId, characterId, now())

    suspend fun delete(
        userId: String,
        characterId: String,
        now: Long
    ): Result<CharacterDeletionResult> {
        val character = characterRepository.getCharacterByIdForUser(characterId, userId)
            ?: return Result.failure(IllegalArgumentException("Character does not belong to user"))
        val token = tokenSource.generate()
        val capsuleId = UUID.randomUUID().toString()
        val cleanupTask = CharacterCleanupTaskEntity(
            id = UUID.randomUUID().toString(),
            userId = userId,
            characterId = characterId,
            avatarReference = character.avatar,
            createdAt = now,
            updatedAt = now
        )
        return if (
            transaction.deleteAtomically(
                userId = userId,
                characterId = characterId,
                capsuleFactory = {
                    val memorySnapshot = memorySnapshotProvider.snapshot(userId, characterId)
                    val payload = capsuleBuilder.build(character, memorySnapshot)
                    CharacterMemoryCapsuleEntity(
                        id = capsuleId,
                        userId = userId,
                        sourceCharacterId = characterId,
                        schemaVersion = 2,
                        revivalTokenHash = CharacterMemoryCapsuleToken.hash(token),
                        encryptedRevivalToken = cipher.encrypt(token),
                        encryptedPayload = cipher.encrypt(payload.serialized),
                        createdAt = now,
                        deletedAt = now
                    )
                },
                cleanupTask = cleanupTask
            )
        ) {
            runCatching { cacheCleaner.invalidate(userId, characterId) }
            // 删除成功后立即清理头像/本地状态；失败则留在任务表里由后续 worker 重试。
            runCatching { cleanupProcessor?.processPending(userId, now) }
            Result.success(CharacterDeletionResult(capsuleId, token))
        } else {
            Result.failure(IllegalStateException("Character deletion was not committed"))
        }
    }
}
