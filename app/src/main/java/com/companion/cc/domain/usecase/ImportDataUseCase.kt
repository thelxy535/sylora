package com.companion.cc.domain.usecase

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemoryCapsuleV2Importer
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject

class ImportDataUseCase @Inject constructor(
    private val messageRepository: MessageRepository,
    private val settingsManager: SettingsManager,
    private val characterRepository: CustomCharacterRepository,
    private val memoryCapsuleImporter: MemoryCapsuleV2Importer
) {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    suspend operator fun invoke(jsonString: String): ImportResult {
        return try {
            val exportData = json.decodeFromString<ExportData>(jsonString)
            require(exportData.version in SUPPORTED_VERSIONS) {
                "不支持的导入版本: ${exportData.version}"
            }

            val currentUserId = settingsManager.userIdFlow.first()
            // A new install has a new local identity; the backup owner is provenance, not a lock.
            val ownerRebound = exportData.userId.trim() != currentUserId.trim()

            var charactersImported = 0
            exportData.characters.forEach { source ->
                if (characterRepository.getCharacterByIdForUser(source.id, currentUserId) == null) {
                    characterRepository.saveCharacter(source.copy(userId = currentUserId))
                    charactersImported += 1
                }
            }

            // Import messages before settings: a failed message restore must not alter connection config.
            val messages = exportData.messages.map { exportMsg ->
                Message(
                    id = exportMsg.id,
                    userId = currentUserId,
                    companionId = exportMsg.companionId,
                    role = if (exportMsg.role == "user") MessageRole.USER else MessageRole.ASSISTANT,
                    content = exportMsg.content,
                    timestamp = exportMsg.timestamp,
                    emotion = exportMsg.emotion,
                    mentionedOther = exportMsg.mentionedOther,
                    isDualConversation = exportMsg.isDualConversation,
                    replyToId = exportMsg.replyToId,
                    createdAt = exportMsg.createdAt.takeIf { it > 0L } ?: exportMsg.timestamp,
                    importance = exportMsg.importance.coerceIn(0, 100),
                    action = exportMsg.action,
                    isFavorited = exportMsg.isFavorited,
                    imageUrl = exportMsg.imageUrl,
                    imageAnalysis = exportMsg.imageAnalysis,
                    origin = exportMsg.origin
                )
            }
            val messagesImported = messageRepository.saveMessagesIgnoringExisting(messages)

            var memoryCapsulesImported = 0
            var memoriesImported = 0
            var memoryError: String? = null
            exportData.memoryCapsules.forEach { capsule ->
                val companionId = MemoryScopeKey.companionId(capsule.scopeKey)
                if (companionId == null) {
                    if (memoryError == null) memoryError = "记忆胶囊缺少角色标识"
                    return@forEach
                }
                try {
                    val report = memoryCapsuleImporter.importCapsule(
                        capsule = capsule,
                        targetScopeKey = MemoryScopeKey.forCharacter(currentUserId, companionId),
                        allowScopeRebind = true
                    ).getOrThrow()
                    memoryCapsulesImported += 1
                    memoriesImported += report.insertedNodes
                } catch (e: Exception) {
                    if (memoryError == null) memoryError = e.message
                }
            }

            var settingsImported = false
            var settingsError: String? = null
            suspend fun applySetting(block: suspend () -> Unit) {
                try {
                    block()
                    settingsImported = true
                } catch (e: Exception) {
                    if (settingsError == null) settingsError = e.message
                }
            }
            if (exportData.settings.apiKey.isNotBlank()) {
                applySetting { settingsManager.saveApiKey(exportData.settings.apiKey) }
            }
            if (exportData.settings.baseURL.startsWith("https://", ignoreCase = true)) {
                applySetting { settingsManager.saveBaseUrl(exportData.settings.baseURL) }
            }
            if (exportData.settings.model.isNotBlank()) {
                applySetting { settingsManager.saveModel(exportData.settings.model) }
            }

            ImportResult.Success(
                messagesImported = messagesImported,
                settingsImported = settingsImported,
                charactersImported = charactersImported,
                messagesSkipped = (messages.size - messagesImported).coerceAtLeast(0),
                memoryCapsulesImported = memoryCapsulesImported,
                memoriesImported = memoriesImported,
                ownerRebound = ownerRebound,
                settingsError = settingsError,
                memoryError = memoryError
            )

        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "导入失败")
        }
    }

    private companion object {
        val SUPPORTED_VERSIONS = setOf("1.0", "2.0", "2.1")
    }
}

sealed class ImportResult {
    data class Success(
        val messagesImported: Int,
        val settingsImported: Boolean,
        val charactersImported: Int = 0,
        val messagesSkipped: Int = 0,
        val memoryCapsulesImported: Int = 0,
        val memoriesImported: Int = 0,
        val ownerRebound: Boolean = false,
        val settingsError: String? = null,
        val memoryError: String? = null
    ) : ImportResult()

    data class Error(val message: String) : ImportResult()
}
