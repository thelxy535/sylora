package com.companion.cc.data.backup

import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.usecase.ExportDataUseCase
import com.companion.cc.domain.usecase.ImportDataUseCase
import com.companion.cc.domain.usecase.ImportResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class BackupRestoreUseCaseTest {
    private val users = mock<CurrentUserProvider>()
    private val exports = mock<ExportDataUseCase>()
    private val imports = mock<ImportDataUseCase>()
    private val codec = mock<BackupCodec>()
    private val trash = mock<RestoreTrashStore>()
    private val restore = BackupRestoreUseCase(exports, imports, codec, mock(), trash, users)
    private fun legacy(owner: String) = """{"version":"2.1","exportDate":"today","userId":"$owner","messages":[],"settings":{}}"""

    @Test fun untrustedAndUnreadableFilesCannotTriggerWrites() = runTest {
        whenever(users.requireUserId()).thenReturn("new")
        assertTrue(restore.restoreArchive("{bad") is RestoreOutcome.Failure)
        assertTrue(restore.restoreArchive(legacy("old")) is RestoreOutcome.Failure)
        verifyNoInteractions(exports, imports, trash)
    }

    @Test fun migrationRequiresVerifiedSnapshotBeforeRebinding() = runTest {
        whenever(users.requireUserId()).thenReturn("new")
        whenever(exports.invoke()).thenReturn(legacy("new"))
        whenever(codec.canUseDeviceKey()).thenReturn(true)
        whenever(codec.seal(eq(legacy("new")), eq("new"), isNull(), eq(true), any(), any())).thenReturn("encrypted")
        whenever(trash.readArchive(any())).thenReturn("bad", "encrypted")
        whenever(codec.open(eq("bad"), isNull())).doAnswer { throw CorruptBackupException() }
        whenever(codec.open(eq("encrypted"), isNull())).thenReturn(OpenedBackup("new", 1, "", BackupFormat.PROTECTION_DEVICE,
            Json.parseToJsonElement(legacy("new"))))
        assertTrue(restore.restoreArchive(legacy("old"), allowOwnerRebind = true) is RestoreOutcome.Failure)
        verifyNoInteractions(imports)
        verify(trash, never()).prune(any(), any())
        whenever(imports.restoreStrict(any(), eq("new"))).thenReturn(ImportResult(1, 0, 0, 0, 0, true, 0))
        val success = restore.restoreArchive(legacy("old"), allowOwnerRebind = true) as RestoreOutcome.Success
        assertTrue(success.rebound)
        assertNotNull(success.safetySnapshotId)
        verify(imports).restoreStrict(argThat { userId == "old" }, eq("new"))
    }

    @Test fun storyCountsFromARestoreReachTheUser() = runTest {
        whenever(users.requireUserId()).thenReturn("owner")
        whenever(exports.invoke()).thenReturn(legacy("owner"))
        whenever(codec.canUseDeviceKey()).thenReturn(true)
        whenever(codec.seal(any(), eq("owner"), isNull(), eq(true), any(), any())).thenReturn("encrypted")
        whenever(trash.readArchive(any())).thenReturn("encrypted")
        whenever(codec.open(eq("encrypted"), isNull())).thenReturn(
            OpenedBackup("owner", 1, "", BackupFormat.PROTECTION_DEVICE, Json.parseToJsonElement(legacy("owner")))
        )
        whenever(imports.restoreStrict(any(), eq("owner")))
            .thenReturn(ImportResult(1, 0, 0, 0, 0, false, 0, storiesImported = 2, storiesSkipped = 1))

        val success = restore.restoreArchive(legacy("owner")) as RestoreOutcome.Success

        assertEquals(2, success.storiesImported)
        assertEquals(1, success.storiesSkipped)
    }

    @Test fun unavailableDeviceProtectionDoesNotFallBackToPlaintext() = runTest {
        whenever(users.requireUserId()).thenReturn("owner")
        whenever(exports.invoke()).thenReturn(legacy("owner"))
        whenever(codec.canUseDeviceKey()).thenReturn(false)
        val outcome = restore.restoreArchive(legacy("owner")) as RestoreOutcome.Failure
        assertTrue(outcome.message.contains("安全密钥"))
        verifyNoInteractions(imports, trash)
    }
}
