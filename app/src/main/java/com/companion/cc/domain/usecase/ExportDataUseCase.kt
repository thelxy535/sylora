package com.companion.cc.domain.usecase

import com.companion.cc.data.group.GroupStore
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.repository.MemoryCapsuleV2Builder
import com.companion.cc.data.story.StoryWorldStore
import com.companion.cc.domain.memory.MemoryScopeKey
import com.companion.cc.domain.model.*
import com.companion.cc.domain.repository.MessageRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import javax.inject.Inject

class ExportDataUseCase @Inject constructor(
    private val messageRepository: MessageRepository,
    private val settingsManager: SettingsManager,
    private val characterRepository: com.companion.cc.domain.repository.CustomCharacterRepository,
    private val memoryCapsuleBuilder: MemoryCapsuleV2Builder,
    private val groupStore: GroupStore,
    private val storyWorldStore: StoryWorldStore
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    suspend operator fun invoke(): String {
        val userId = settingsManager.userIdFlow.first()

        val allMessages = messageRepository.backupMessages(userId)
        val characters = characterRepository.getCharactersByUser(userId).first()
        val groups = groupStore.export(userId)
        val companionIds = buildSet {
            characters.forEach { add(it.id) }
            allMessages.forEach { add(it.companionId) }
            memoryCapsuleBuilder.scopesForUser(userId)
                .mapNotNullTo(this) { MemoryScopeKey.companionId(it) }
        }
        val memoryCapsules = companionIds.sorted().map { companionId ->
            memoryCapsuleBuilder.build(
                MemoryScopeKey.forCharacter(userId, companionId)
            ).getOrThrow()
        }

        val exportData = ExportData(
            version = "2.1",
            exportDate = Instant.now().toString(),
            userId = userId,
            messages = allMessages.map { it.toExportMessage() },
            characters = characters,
            memoryCapsules = memoryCapsules,
            groups = groups,
            stories = storyWorldStore.stories(userId),
            // Legacy endpoint URLs can contain credentials in their query or path.
            settings = ExportSettings()
        )

        return json.encodeToString(exportData)
    }

    private fun Message.toExportMessage() = ExportMessage(
        id = id,
        userId = userId,
        companionId = companionId,
        role = if (role == MessageRole.USER) "user" else "assistant",
        content = content,
        timestamp = timestamp,
        emotion = emotion,
        mentionedOther = mentionedOther,
        isDualConversation = isDualConversation,
        replyToId = replyToId,
        createdAt = createdAt,
        importance = importance,
        action = action,
        isFavorited = isFavorited,
        imageUrl = imageUrl,
        imageAnalysis = imageAnalysis,
        origin = origin
    )
}
