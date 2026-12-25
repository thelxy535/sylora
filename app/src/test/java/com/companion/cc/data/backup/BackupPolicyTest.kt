package com.companion.cc.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPolicyTest {
    @Test
    fun accountIsolationRequiresMatchingOwner() {
        assertTrue(BackupPolicy.canRestoreOwner("user-1", "user-1"))
        assertFalse(BackupPolicy.canRestoreOwner("user-2", "user-1"))
        assertFalse(BackupPolicy.canRestoreOwner("", "user-1"))
        assertFalse(BackupPolicy.canRestoreOwner("  ", "user-1"))
    }

    @Test
    fun metadataVisibilityIsOwnerScoped() {
        val meta = BackupMeta(
            name = "auto-1.sylora",
            kind = BackupPolicy.KIND_AUTO,
            createdAt = 1,
            ownerId = "user-1",
            protection = BackupFormat.PROTECTION_DEVICE
        )
        assertTrue(BackupPolicy.visibleTo(meta, "user-1"))
        assertFalse(BackupPolicy.visibleTo(meta, "user-2"))
    }

    @Test
    fun foreignCharacterIdIsNeverOverwritten() {
        assertEquals(
            BackupPolicy.CharacterRestoreAction.INSERT,
            BackupPolicy.characterAction(null, "user-1")
        )
        assertEquals(
            BackupPolicy.CharacterRestoreAction.KEEP_EXISTING,
            BackupPolicy.characterAction("user-1", "user-1")
        )
        assertEquals(
            BackupPolicy.CharacterRestoreAction.CONFLICT_OTHER_ACCOUNT,
            BackupPolicy.characterAction("user-2", "user-1")
        )
    }

    @Test
    fun capsuleScopesMustBeUniqueAndResolvable() {
        assertFalse(BackupPolicy.hasDuplicateCapsuleScopes(listOf("user:u:companion:a")))
        assertTrue(
            BackupPolicy.hasDuplicateCapsuleScopes(
                listOf("user:u:companion:a", "user:u:companion:a")
            )
        )
        assertTrue(BackupPolicy.hasDuplicateCapsuleScopes(listOf("")))
    }

    @Test
    fun exportVersionsAndRolesAreValidated() {
        assertTrue(BackupPolicy.isSupportedVersion("2.1"))
        assertFalse(BackupPolicy.isSupportedVersion("3.0"))
        assertTrue(BackupPolicy.isSupportedMessageRole("user"))
        assertTrue(BackupPolicy.isSupportedMessageRole("assistant"))
        assertFalse(BackupPolicy.isSupportedMessageRole("system"))
    }

    @Test
    fun retentionKeepsPreviousUpgradeBackups() {
        assertTrue(BackupPolicy.retentionKeep(BackupPolicy.KIND_UPGRADE) >= 2)
        assertTrue(BackupPolicy.retentionKeep(BackupPolicy.KIND_AUTO) >= 2)
        assertTrue(BackupPolicy.retentionKeep(BackupPolicy.KIND_TRASH) >= 2)
    }
}