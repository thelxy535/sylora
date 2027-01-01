package com.companion.cc.domain.usecase

import com.companion.cc.data.backup.BackupPolicy
import com.companion.cc.data.backup.DatabaseTransaction
import com.companion.cc.data.group.GroupStore
import com.companion.cc.domain.group.GroupRules
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemoryCapsuleV2Importer
import com.companion.cc.data.story.StoryRestoreReport
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.memory.MemoryCapsuleV2Validator
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.domain.repository.MessageRepository
import com.companion.cc.domain.story.StoryLimits
import com.companion.cc.domain.story.StoryScene
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Only reached through backup verification and an encrypted pre-restore snapshot. */
class ImportDataUseCase @Inject constructor(
    private val messageRepository: MessageRepository,
    private val settingsManager: SettingsManager,
    private val characterRepository: CustomCharacterRepository,
    private val memoryCapsuleImporter: MemoryCapsuleV2Importer,
    private val transaction: DatabaseTransaction,
    private val groupStore: GroupStore,
    private val storyWorldStore: StoryWorldStore
) {
    suspend fun restoreStrict(exportData: ExportData, currentUserId: String): ImportResult {
        validateForRestore(exportData)
        // Room is the only story store; drain the legacy DataStore blob first so the
        // restore transaction never spans two different transactional stores.
        storyWorldStore.ensureLegacyImported(currentUserId)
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
        validateStories(exportData)
    }

    /** Story saves are optional in older backups, but complete when present. */
    private fun validateStories(exportData: ExportData) {
        val stories = exportData.stories
        require(stories.size <= StoryLimits.WORLDS) { "备份中的故事数量超出上限" }
        val ids = stories.map { it.id.trim() }
        require(ids.all { it.isNotBlank() } && ids.size == ids.toSet().size) {
            "备份中存在无效或重复的故事 ID"
        }
        val titles = stories.map { it.title }
        require(titles.all { it.isNotBlank() && it.length <= StoryLimits.TITLE }) { "备份中存在无效的故事标题" }
        stories.forEach { story ->
            require(story.setting.isNotBlank() && story.setting.length <= StoryLimits.SETTING) {
                "备份中存在无效的世界设定"
            }
            require(story.opening.length <= StoryLimits.OPENING) { "备份中的开场过长" }
            require(story.cast.isNotEmpty() && story.cast.size <= StoryLimits.CAST) { "备份中的故事角色数量无效" }
            val castIds = story.cast.map { it.id }
            require(castIds.all { it.isNotBlank() && it == it.trim() } && castIds.size == castIds.toSet().size) {
                "备份中存在无效或重复的故事角色 ID"
            }
            require(story.cast.all { it.name.isNotBlank() && it.name.length <= StoryLimits.NAME && it.description.length <= StoryLimits.ROLE }) {
                "备份中存在无效的故事角色名"
            }
            require(story.protagonistId in castIds && story.playerId in castIds) {
                "备份中的故事视角角色无效"
            }
            require(story.turns.size + (if (story.pending == null) 0 else 1) <= StoryLimits.TURNS) { "备份中的故事回合数超出上限" }
            require(story.directive.tone.length <= StoryLimits.TONE) { "备份中的写作要求过长" }
            val known = castIds.toSet()
            val actionIds = story.turns.map { it.action.id.trim() }
            require(actionIds.all { it.isNotEmpty() } && actionIds.size == actionIds.toSet().size) {
                "备份中存在无效或重复的故事回合 ID"
            }
            require(story.turns.all { it.action.actorId in known }) { "故事的回合引用了不存在的角色" }
            require(story.turns.all { it.action.text.isNotBlank() && it.action.text.length <= StoryLimits.ACTION }) {
                "备份中的故事行动无效"
            }
            require(story.turns.all { turn ->
                turn.beats.size in 1..StoryLimits.BEATS && turn.beats.all { beat ->
                    beat.text.isNotBlank() && beat.text.length <= StoryLimits.BEAT &&
                        (beat.actorId == null || beat.actorId in known)
                }
            }) { "备份中的故事续写引用了不存在的角色或无效内容" }
            require(story.turns.all { turn ->
                turn.action.targetId?.let { it in known && it != turn.action.actorId } ?: true
            }) { "故事的回合引用了不存在的说话对象" }
            fun valid(scene: StoryScene) = scene.location.length <= StoryLimits.LOCATION && scene.time.length <= StoryLimits.TIME &&
                scene.present.size <= known.size && scene.present.distinct().size == scene.present.size && scene.present.all { it in known }
            require(valid(story.scene) && story.turns.all { it.scene?.let(::valid) != false }) { "备份中的故事场面无效" }
            story.pending?.let { pending ->
                require(pending.id.isNotBlank() && pending.id.trim() !in actionIds && pending.actorId in known) { "故事的待续写行动无效" }
                require(pending.text.isNotBlank() && pending.text.length <= StoryLimits.ACTION) {
                    "备份中的待续写行动无效"
                }
                require(pending.targetId?.let { it in known && it != pending.actorId } ?: true) {
                    "故事的待续写行动引用了不存在的说话对象"
                }
            }
            val loreIds = story.lore.map { it.id.trim() }
            require(loreIds.all { it.isNotEmpty() } && loreIds.size == loreIds.toSet().size) {
                "备份中存在无效或重复的世界书条目 ID"
            }
            require(story.lore.all { it.text.isNotBlank() && it.text.length <= StoryLimits.LORE_TEXT &&
                it.keys.size in 1..StoryLimits.LORE_KEYS && it.keys.all(String::isNotBlank) }) {
                "备份中存在无效的世界书条目"
            }
            require(story.lore.size <= StoryLimits.LORE) { "备份中的世界书条目超出上限" }
            require(story.suggestions.size <= StoryLimits.SUGGESTIONS &&
                story.suggestions.all { it.length <= StoryLimits.SUGGESTION }) { "备份中的行动建议超出上限" }
        }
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

        val stories: StoryRestoreReport = if (exportData.stories.isEmpty()) StoryRestoreReport()
        else storyWorldStore.restore(currentUserId, exportData.stories)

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
            groupsImported = groupsImported,
            storiesImported = stories.imported,
            storiesSkipped = stories.skippedLocal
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
    val groupsImported: Int = 0,
    val storiesImported: Int = 0,
    val storiesSkipped: Int = 0
)