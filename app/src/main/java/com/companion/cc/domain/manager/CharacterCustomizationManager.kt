package com.companion.cc.domain.manager

import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 角色自定义管理器
 *
 * 负责：
 * 1. 创建、更新、删除自定义角色
 * 2. 生成动态 System Prompt
 * 3. 集成到现有 PersonalityManager
 */
@Singleton
class CharacterCustomizationManager @Inject constructor(
    private val characterRepository: CustomCharacterRepository,
    private val personalityManager: PersonalityManager,
    private val messageRepository: MessageRepository,
    private val memoryLayerManager: MemoryLayerManager,
    private val vectorMemoryManager: VectorMemoryManager,
    private val deletionService: com.companion.cc.domain.character.CharacterDeletionService
) {

    /**
     * 创建新的自定义角色
     */
    suspend fun createCharacter(
        userId: String,
        name: String,
        description: String,
        personality: PersonalityTraits,
        backstory: String,
        greetingMessage: String = "你好，我是 $name",
        exampleDialogues: List<ExampleDialogue> = emptyList(),
        voiceConfig: VoiceConfig? = null,
        behaviorRules: BehaviorRules? = null,
        scenario: String = "",
        alternateGreetings: List<String> = emptyList(),
        creatorNotes: String = "",
        creator: String = "",
        characterVersion: String = "1.0",
        tags: List<String> = emptyList(),
        systemPromptOverride: String = "",
        postHistoryInstructions: String = "",
        characterBook: List<com.companion.cc.domain.model.CharacterBookEntry> = emptyList(),
        rhythm: com.companion.cc.domain.character.CompanionRhythm = com.companion.cc.domain.character.CompanionRhythm()
    ): CustomCharacter {
        val characterId = UUID.randomUUID().toString()
        val character = CustomCharacter(
            id = characterId,
            userId = userId,
            name = name,
            avatar = null,
            description = description,
            personality = personality,
            backstory = backstory,
            greetingMessage = greetingMessage,
            exampleDialogues = exampleDialogues,
            voiceConfig = voiceConfig,
            behaviorRules = behaviorRules,
            scenario = scenario,
            alternateGreetings = alternateGreetings,
            creatorNotes = creatorNotes,
            creator = creator,
            characterVersion = characterVersion,
            tags = tags,
            systemPromptOverride = systemPromptOverride,
            postHistoryInstructions = postHistoryInstructions,
            characterBook = characterBook,
            rhythm = rhythm
        )

        // 保存到数据库
        characterRepository.saveCharacter(character)

        return character
    }

    suspend fun saveImportedCharacter(character: CustomCharacter): CustomCharacter {
        characterRepository.saveCharacter(character)
        return character
    }

    /**
     * 更新角色
     */
    suspend fun updateCharacter(character: CustomCharacter): CustomCharacter {
        characterRepository.updateCharacter(character)
        // A stale persona cache would keep speaking with the pre-edit configuration.
        personalityManager.removeResolvedConfig(character.id)
        memoryLayerManager.invalidateCharacter(character.userId, character.id)
        return character
    }

    /**
     * 删除角色（级联删除所有相关数据）
     *
     * 角色消息、情绪、日程、向量记忆与运行时缓存的清理都发生在
     * CharacterDeletionService 的同一事务/清理流程内。
     */
    suspend fun deleteCharacter(userId: String, characterId: String) {
        // 删除服务成功后统一失效人格/记忆/向量/会话缓存，避免多处各清一半。
        deletionService.delete(userId, characterId).getOrThrow()
    }

    /**
     * 获取角色
     */
    suspend fun getCharacter(userId: String, characterId: String): CustomCharacter? {
        return characterRepository.getCharacterByIdForUser(characterId, userId)
    }

    /**
     * 获取用户的所有角色
     */
    fun getUserCharacters(userId: String): Flow<List<CustomCharacter>> {
        return characterRepository.getCharactersByUser(userId)
    }
}
