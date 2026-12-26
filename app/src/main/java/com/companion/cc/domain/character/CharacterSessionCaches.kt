package com.companion.cc.domain.character

import java.util.concurrent.ConcurrentHashMap

/** Drafts are process-local. Chat history comes from the active Room branch only. */
object CharacterSessionCaches {
    private val drafts = ConcurrentHashMap<String, String>()

    fun messageKey(userId: String, companionId: String): String = "${userId.length}:$userId$companionId"

    fun saveDraft(companionId: String, text: String) {
        drafts[companionId] = text
    }

    fun draft(companionId: String): String = drafts[companionId] ?: ""

    fun clearDraft(companionId: String) {
        drafts.remove(companionId)
    }

    fun clearForCharacter(userId: String, characterId: String) {
        clearDraft(messageKey(userId, characterId))
    }
}