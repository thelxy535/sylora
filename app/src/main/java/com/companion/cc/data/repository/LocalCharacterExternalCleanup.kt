package com.companion.cc.data.repository

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.local.entity.CharacterCleanupTaskEntity
import com.companion.cc.domain.character.CharacterExternalCleanup
import com.companion.cc.domain.character.CharacterSessionCaches
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Deletes private files and per-character state captured by the cleanup task. */
@Singleton
class LocalCharacterExternalCleanup @Inject constructor(
    private val settingsManager: SettingsManager,
    private val portraits: CharacterPortraitStore
) : CharacterExternalCleanup {
    override suspend fun cleanup(task: CharacterCleanupTaskEntity) {
        task.avatarReference?.let { reference ->
            val file = reference
                .takeIf { it.startsWith("file://") }
                ?.let { runCatching { File(java.net.URI(it)) }.getOrNull() }
            if (file != null && file.exists() && !file.delete()) {
                throw IllegalStateException("Unable to delete character avatar")
            }
        }
        portraits.clear(task.userId, task.characterId)
        settingsManager.clearCharacterData(task.userId, task.characterId)
        CharacterSessionCaches.clearForCharacter(task.userId, task.characterId)
    }
}
