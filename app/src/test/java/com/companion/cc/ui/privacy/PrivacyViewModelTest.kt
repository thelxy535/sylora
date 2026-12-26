package com.companion.cc.ui.privacy

import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.backup.BackupMeta
import com.companion.cc.data.backup.BackupRestoreUseCase
import com.companion.cc.data.backup.LocalBackupManager
import com.companion.cc.data.backup.LocalBackupScheduler
import com.companion.cc.data.backup.ManualArchive
import com.companion.cc.data.privacy.PrivacyPreferences
import com.companion.cc.domain.identity.CurrentUserProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.*
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PrivacyViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val manager = mock<LocalBackupManager>()
    private val scheduler = mock<LocalBackupScheduler>()
    private val lastBackup = MutableStateFlow(0L)
    private val periodic = MutableStateFlow(false)
    private val preferences = mock<PrivacyPreferences> {
        on { lastBackupAt } doReturn lastBackup
        on { periodicBackupEnabled } doReturn periodic
    }
    private val restore = mock<BackupRestoreUseCase>()
    private val users = object : CurrentUserProvider {
        override val userId = MutableStateFlow("a")
        override suspend fun requireUserId() = userId.value
    }

    private suspend fun model(): PrivacyViewModel {
        whenever(manager.createManualArchive(null, false)).thenReturn(ManualArchive("a.sylora", "private", "none"))
        whenever(restore.listLocalBackups()).thenReturn(emptyList())
        whenever(restore.listTrash()).thenReturn(emptyList())
        return PrivacyViewModel(preferences, manager, restore, scheduler, mock(), users)
    }

    @Test fun anUnscheduledBackupIsNotReportedAsEnabled() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        doAnswer {
            periodic.value = it.getArgument<Boolean>(0)
            null
        }.whenever(preferences).setPeriodicBackupEnabled(any())
        whenever(scheduler.sync()).thenThrow(IllegalStateException("unavailable"))
        vm.setPeriodicBackupEnabled(true)
        runCurrent()
        assertFalse(vm.periodicBackupEnabled.value)
        assertTrue(vm.message.value.orEmpty().contains("无法安排"))
    }

    @Test fun backgroundSnapshotRefreshesTheCurrentOwnersBackupsOnly() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        val own = BackupMeta("a.sylora", "auto", 100L, "a", "device")
        whenever(restore.listLocalBackups()).thenReturn(listOf(own, own.copy(ownerId = "b", name = "b.sylora")))
        lastBackup.value = 100L
        runCurrent()
        assertEquals(listOf(own), vm.backups.value)
        users.userId.value = "b"
        runCurrent()
        assertEquals("b.sylora", vm.backups.value.single().name)
    }

    @Test fun blankPassphraseCannotProduceAPlainDocument() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        for (password in listOf("", "        ", "1234567")) {
            vm.exportEncrypted(password)
            runCurrent()
            assertNull(vm.pendingExport.value)
            assertTrue(vm.message.value.orEmpty().contains("口令"))
        }
        verify(manager, never()).createManualArchive(anyOrNull(), any())
    }

    @Test fun cancellationAndAccountChangeInvalidateDocumentRequests() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        vm.exportPlain()
        runCurrent()
        assertTrue(vm.requestDocument())
        assertFalse(vm.requestDocument())
        vm.consumePendingExport()
        assertNull(vm.pendingExport.value)
        vm.exportPlain()
        runCurrent()
        assertTrue(vm.requestDocument())
        users.userId.value = "b"
        runCurrent()
        vm.saveDocument { fail("old data written after identity changed") }
        runCurrent()
        assertNull(vm.pendingExport.value)
        assertFalse(vm.requestDocument())
    }

    @Test fun writeFailureIsVisibleAndDoesNotRepeatOnRecomposition() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        vm.exportPlain()
        runCurrent()
        assertTrue(vm.requestDocument())
        vm.saveDocument { content ->
            assertEquals("private", content)
            throw IOException("磁盘已满")
        }
        vm.busy.first { !it }
        assertEquals("磁盘已满", vm.message.value)
        assertFalse(vm.requestDocument())
        assertNull(vm.pendingExport.value)
    }

    @Test fun obsoleteConfirmationCannotRestoreIntoNextAccount() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        vm.prepareRestore { "archive" }
        vm.busy.first { !it }
        val pending = requireNotNull(vm.pendingRestore.value)
        users.userId.value = "b"
        runCurrent()
        vm.restoreArchive(pending, null, true)
        runCurrent()
        assertNull(vm.pendingRestore.value)
        verify(restore, never()).restoreArchive(any(), anyOrNull(), any())
    }
}
