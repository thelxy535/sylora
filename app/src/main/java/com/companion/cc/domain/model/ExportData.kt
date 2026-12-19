package com.companion.cc.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class ExportData(
    val version: String = "2.0",
    val exportDate: String,
    val userId: String,
    val messages: List<ExportMessage>,
    val settings: ExportSettings,
    /** User-authored characters; absent in 1.0 backups. */
    val characters: List<CustomCharacter> = emptyList()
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

@Serializable
data class ExportSettings(
    @Transient val apiKey: String = "",
    val baseURL: String = "",
    val model: String = ""
)
