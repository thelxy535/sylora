package com.companion.cc.domain.character

import com.companion.cc.domain.model.Message
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-local chat caches. Entries are scoped by user and character so a
 * deletion or account switch can never surface stale conversation content.
 */
object CharacterSessionCaches {
    val messages = ConcurrentHashMap<String, List<Message>>()
    private val drafts = ConcurrentHashMap<String, String>()

    fun messageKey(userId: String, companionId: String): String = "$userId:$companionId"

    fun saveDraft(companionId: String, text: String) {
        drafts[companionId] = text
    }

    fun draft(companionId: String): String = drafts[companionId] ?: ""

    fun clearDraft(companionId: String) {
        drafts.remove(companionId)
    }

    fun clearForCharacter(userId: String, characterId: String) {
        messages.remove(messageKey(userId, characterId))
        drafts.remove(characterId)
    }
}