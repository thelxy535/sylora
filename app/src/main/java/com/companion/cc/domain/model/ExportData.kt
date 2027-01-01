package com.companion.cc.domain.model

import com.companion.cc.domain.memory.MemoryCapsuleV2
import com.companion.cc.domain.story.StoryWorld
import kotlinx.serialization.Serializable

@Serializable
data class ExportData(
    val version: String = "2.1",
    val exportDate: String,
    val userId: String,
    val messages: List<ExportMessage>,
    val settings: ExportSettings,
    /** User-authored characters; absent in 1.0 backups. */
    val characters: List<CustomCharacter> = emptyList(),
    /** Formal Memory 2.0 graph per companion, including sources and audit history. */
    val memoryCapsules: List<MemoryCapsuleV2> = emptyList(),
    /** Multi-character group rooms with membership barriers and shared-memory flags. */
    val groups: List<ExportGroup> = emptyList(),
    /**
     * Interactive-novel saves with every field the story UI writes (待续写行动、
     * 场面、世界书, turns, directive). Absent in 1.0/2.0/2.1 backups, which
     * simply restore no stories.
     */
    val stories: List<StoryWorld> = emptyList()
)

@Serializable
data class ExportGroup(
    val id: String,
    val userId: String,
    val name: String,
    val mode: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val members: List<ExportGroupMember> = emptyList(),
    val lines: List<ExportGroupLine> = emptyList()
)

@Serializable
data class ExportGroupMember(
    val characterId: String,
    val joinedAfterSeq: Long = 0L,
    val joinedAt: Long = 0L
)

@Serializable
data class ExportGroupLine(
    val id: String,
    val seq: Long,
    val senderId: String? = null,
    val senderName: String,
    val text: String,
    val createdAt: Long = 0L,
    val remembered: Boolean = false
)

@Serializable
data class ExportMessage(
    val id: String,
    val userId: String,
    val companionId: String = "xiaocan",
    val role: String,
    val content: String,
    val timestamp: Long,
    val emotion: String? = null,
    val mentionedOther: Boolean = false,
    val isDualConversation: Boolean = false,
    val replyToId: String? = null,
    val createdAt: Long = 0L,
    val importance: Int = 50,
    val action: String? = null,
    val isFavorited: Boolean = false,
    val imageUrl: String? = null,
    val imageAnalysis: String? = null,
    val origin: String = "chat"
)

/**
 * Connection settings only. API keys and other credentials are intentionally
 * absent so plaintext exports can never leak them.
 */
@Serializable
data class ExportSettings(
    val baseURL: String = "",
    val model: String = ""
)
