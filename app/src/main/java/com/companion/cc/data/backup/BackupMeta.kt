package com.companion.cc.data.backup

import kotlinx.serialization.Serializable

/**
 * Human-readable index kept next to an encrypted archive. It contains no chat
 * content and no secrets: only owner linkage and counts for UI listing.
 */
@Serializable
data class BackupMeta(
    val name: String,
    val kind: String,
    val createdAt: Long,
    val ownerId: String,
    val protection: String,
    val messageCount: Int = 0,
    val characterCount: Int = 0,
    val memoryCapsuleCount: Int = 0,
    val storyCount: Int = 0,
    val sizeBytes: Long = 0L
)

object BackupPolicy {
    val SUPPORTED_EXPORT_VERSIONS = setOf("1.0", "2.0", "2.1")
    val SUPPORTED_MESSAGE_ROLES = setOf("user", "assistant")

    const val KIND_AUTO = "auto"
    const val KIND_UPGRADE = "upgrade"
    const val KIND_TRASH = "trash"

    fun isSupportedVersion(version: String): Boolean = version.trim() in SUPPORTED_EXPORT_VERSIONS

    fun isSupportedMessageRole(role: String): Boolean = role.trim() in SUPPORTED_MESSAGE_ROLES

    fun canRestoreOwner(ownerId: String, currentUserId: String): Boolean {
        val owner = ownerId.trim()
        return owner.isNotEmpty() && owner == currentUserId.trim()
    }

    fun visibleTo(meta: BackupMeta, currentUserId: String): Boolean =
        canRestoreOwner(meta.ownerId, currentUserId)

    fun retentionKeep(kind: String): Int = when (kind) {
        KIND_UPGRADE -> 3
        KIND_AUTO -> 5
        else -> 5
    }

    fun safeArchiveName(name: String): Boolean =
        name.length <= 128 &&
            !name.contains("..") &&
            name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*")) &&
            name.endsWith(".sylora") &&
            !name.endsWith(".json")

    fun archiveName(kind: String, createdAt: Long): String {
        val prefix = kind.filter { it.isLetterOrDigit() || it == '-' }.ifBlank { KIND_AUTO }
        return "$prefix-$createdAt-${java.util.UUID.randomUUID()}.sylora"
    }

    enum class CharacterRestoreAction { INSERT, KEEP_EXISTING, CONFLICT_OTHER_ACCOUNT }

    /** Never let a foreign archive hijack or overwrite a character id. */
    fun characterAction(existingOwnerUserId: String?, currentUserId: String): CharacterRestoreAction =
        when {
            existingOwnerUserId == null -> CharacterRestoreAction.INSERT
            existingOwnerUserId.trim() == currentUserId.trim() -> CharacterRestoreAction.KEEP_EXISTING
            else -> CharacterRestoreAction.CONFLICT_OTHER_ACCOUNT
        }

    fun hasDuplicateCapsuleScopes(scopeKeys: List<String>): Boolean {
        val normalized = scopeKeys.map { it.trim() }
        return normalized.any { it.isEmpty() } || normalized.size != normalized.toSet().size
    }
}