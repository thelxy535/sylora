package com.companion.cc.domain.usecase

import com.companion.cc.data.backup.BackupPolicy
import com.companion.cc.data.backup.DatabaseTransaction
import com.companion.cc.data.group.GroupStore
import com.companion.cc.domain.group.GroupRules
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemoryCapsuleV2Importer
import com.companion.cc.domain.memory.MemoryCapsuleV2Validator
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Only reached through backup verification and an encrypted pre-restore snapshot. */
class ImportDataUseCase @Inject constructor(
    private val messageRepository: MessageRepository,
    private val settingsManager: SettingsManager,
    private val characterRepository: CustomCharacterRepository,
    private val memoryCapsuleImporter: MemoryCapsuleV2Importer,
    private val transaction: DatabaseTransaction,
    private val groupStore: GroupStore
) {
    suspend fun restoreStrict(exportData: ExportData, currentUserId: String): ImportResult {
        validateForRestore(exportData)
        return transaction.run {
            check(settingsManager.userIdFlow.first() == currentUserId) { "当前账户已更改" }
            val result = applyWrites(exportData, currentUserId)
            check(settingsManager.userIdFlow.first() == currentUserId) { "恢复期间账户已更改" }
            result
        }
    }

    private fun validateForRestore(exportData: ExportData) {
        require(exportData.userId.isNotBlank()) { "备份缺少账户标识" }
        require(BackupPolicy.isSupportedVersion(exportData.version)) {
            "不支持的导入版本: ${exportData.version}"
        }
        exportData.messages.forEachIndexed { index, message ->
            require(message.userId == exportData.userId) { "备份中含有其他账户的消息" }
            require(message.id.isNotBlank()) { "第 ${index + 1} 条消息缺少 ID" }
            require(BackupPolicy.isSupportedMessageRole(message.role)) {
                "第 ${index + 1} 条消息的角色无效"
            }
            require(message.companionId.isNotBlank()) { "第 ${index + 1} 条消息缺少角色标识" }
        }
        require(exportData.characters.all { it.userId == exportData.userId }) { "角色账户不一致" }
        val characterIds = exportData.characters.map { it.id }
        require(characterIds.all { it.isNotBlank() }) { "备份中存在缺少 ID 的角色" }
        require(characterIds.size == characterIds.toSet().size) { "备份中存在重复的角色 ID" }
        val capsuleScopes = exportData.memoryCapsules.map { it.scopeKey }
        require(!BackupPolicy.hasDuplicateCapsuleScopes(capsuleScopes)) {
            "备份中存在重复或无效的记忆范围"
        }
        exportData.memoryCapsules.forEach { capsule ->
            require(MemoryScopeKey.belongsToUser(capsule.scopeKey, exportData.userId)) { "记忆账户不一致" }
            require(MemoryScopeKey.companionId(capsule.scopeKey) != null) {
                "记忆胶囊缺少角色标识"
            }
            val validation = MemoryCapsuleV2Validator.validate(capsule)
            if (validation.isFailure) {
                throw IllegalArgumentException(
                    validation.exceptionOrNull()?.message ?: "记忆胶囊校验失败"
                )
            }
        }
        validateGroups(exportData)
    }

    private fun validateGroups(exportData: ExportData) {
        val groups = exportData.groups
        require(groups.all { it.userId == exportData.userId }) { "群聊账户不一致" }
        val ids = groups.map { it.id.trim() }
        require(ids.all { it.isNotBlank() } && ids.size == ids.toSet().size) {
            "备份中存在无效或重复的群聊 ID"
        }
        val lineIds = HashSet<String>()
        groups.forEach { group ->
            GroupRules.validName(group.name)
            GroupRules.validMode(group.mode)
            GroupRules.validMemberIds(group.members.map { it.characterId }, restoring = true)
            require(group.members.all { it.joinedAfterSeq >= 0L && it.joinedAt >= 0L }) {
                "群成员时间无效"
            }
            val seqs = group.lines.map { it.seq }
            require(seqs.all { it > 0L } && seqs.size == seqs.toSet().size) {
                "群消息序号无效"
            }
            group.lines.forEach { line ->
                val lineId = line.id.trim()
                require(lineId.isNotEmpty() && lineIds.add(lineId)) { "备份中存在无效或重复的群消息 ID" }
                require(line.text.isNotBlank()) { "备份中存在空群消息" }
                require(line.senderId == null || line.senderId.isNotBlank()) { "群消息发送者无效" }
                require(line.createdAt >= 0L) { "群消息时间无效" }
            }
        }
    }

    private suspend fun applyWrites(
        exportData: ExportData,
        currentUserId: String
    ): ImportResult {

        var charactersImported = 0
        var charactersSkipped = 0
        exportData.characters.forEach { source ->
            val existing = characterRepository.getCharacterByIdForUser(source.id, currentUserId)
            if (existing != null) {
                charactersSkipped += 1
                return@forEach
            }
            @Suppress("DEPRECATION")
            val anyOwner = characterRepository.getCharacterById(source.id)
            when (BackupPolicy.characterAction(anyOwner?.userId, currentUserId)) {
                BackupPolicy.CharacterRestoreAction.INSERT -> {
                    characterRepository.saveCharacter(source.copy(userId = currentUserId))
                    charactersImported += 1
                }
                BackupPolicy.CharacterRestoreAction.KEEP_EXISTING -> {
                    charactersSkipped += 1
                }
                BackupPolicy.CharacterRestoreAction.CONFLICT_OTHER_ACCOUNT -> {
                    error("角色属于其他账户，已拒绝覆盖")
                }
            }
        }

        val messages = exportData.messages.map { exportMsg ->
            Message(
                id = exportMsg.id,
                userId = currentUserId,
                companionId = exportMsg.companionId,
                role = if (exportMsg.role.trim() == "user") MessageRole.USER else MessageRole.ASSISTANT,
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

        val groupsImported = if (exportData.groups.isEmpty()) 0 else groupStore.import(currentUserId, exportData.groups)

        var memoryCapsulesImported = 0
        var memoriesImported = 0
        exportData.memoryCapsules.forEach { capsule ->
            val companionId = requireNotNull(MemoryScopeKey.companionId(capsule.scopeKey))
            val report = memoryCapsuleImporter.importCapsule(
                capsule = capsule,
                targetScopeKey = MemoryScopeKey.forCharacter(currentUserId, companionId),
                allowScopeRebind = true
            ).getOrThrow()
            memoryCapsulesImported++
            memoriesImported += report.insertedNodes
        }

        return ImportResult(
            messagesImported = messagesImported,
            charactersImported = charactersImported,
            messagesSkipped = (messages.size - messagesImported).coerceAtLeast(0),
            memoryCapsulesImported = memoryCapsulesImported,
            memoriesImported = memoriesImported,
            ownerRebound = exportData.userId != currentUserId,
            charactersSkipped = charactersSkipped,
            groupsImported = groupsImported
        )
    }

}

// Connection settings are device-local. Never redirect the existing API key to an imported endpoint.
data class ImportResult(
    val messagesImported: Int,
    val charactersImported: Int,
    val messagesSkipped: Int,
    val memoryCapsulesImported: Int,
    val memoriesImported: Int,
    val ownerRebound: Boolean,
    val charactersSkipped: Int,
    val groupsImported: Int = 0
)