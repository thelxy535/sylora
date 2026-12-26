package com.companion.cc.ui.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.viewModelScope
import com.companion.cc.MainDispatcherRule
import com.companion.cc.data.backup.BackupStorageException
import com.companion.cc.data.backup.UpgradeBackup
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.update.GithubUpdates
import com.companion.cc.data.update.UpdateRejected
import com.companion.cc.domain.update.AppRelease
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val updates = mock<GithubUpdates>()
    private val selection = MutableStateFlow<String?>(null)
    private val backup = mock<UpgradeBackup>()
    private val target = AppRelease("v9.0.0", "", 512, "a".repeat(64))
    private val installer = Intent(Intent.ACTION_VIEW)
    private lateinit var model: UpdateViewModel

    private val pm = mock<PackageManager>()

    @Before fun setup() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        whenever(pm.canRequestPackageInstalls()).thenReturn(true)
        val context = mock<Context> {
            on { getSharedPreferences("app_updates", Context.MODE_PRIVATE) } doReturn prefs
            on { packageManager } doReturn pm
            on { packageName } doReturn "com.companion.cc"
        }
        val settings = mock<SettingsManager> { on { localModelIdFlow } doReturn selection }
        model = UpdateViewModel(context, updates, settings) { backup }
    }

    private suspend fun complete() = model.viewModelScope.coroutineContext.job.children.toList().joinAll()

    private suspend fun discover() {
        whenever(updates.latest(any())).thenReturn(target)
        model.check(false)
        complete()
    }

    @Test fun ignoringHidesAutomaticNotManualAndChannelChangesInvalidateDownload() = runTest(main.dispatcher) {
        model.check(true)
        runCurrent()
        verifyNoInteractions(updates)
        model.setAuto(true)
        whenever(updates.latest(any())).thenReturn(target)
        model.check(true)
        complete()
        assertTrue(model.notice)
        model.check(true)
        complete()
        verify(updates, times(1)).latest(any())
        model.dismiss(true)
        model.setChannel(!model.previews)
        model.check(true)
        complete()
        assertNull(model.release)
        model.check(false)
        complete()
        assertEquals(target, model.release)
        model.download()
        complete()
        assertTrue(model.downloaded)
        model.setChannel(!model.previews)
        assertFalse(model.downloaded)
        assertNull(model.release)
    }

    @Test fun localModePausesAutomaticChecksWithoutConsumingTheNextCloudCheck() = runTest(main.dispatcher) {
        model.setAuto(true)
        selection.value = "offline"
        model.check(true)
        complete()
        verifyNoInteractions(updates)
        selection.value = null
        whenever(updates.latest(any())).thenReturn(target)
        model.check(true)
        complete()
        assertTrue(model.notice)
    }

    @Test fun switchingToLocalCancelsAutomaticCheckButAllowsAnExplicitCheck() = runTest(main.dispatcher) {
        model.setAuto(true)
        var cancelled = false
        whenever(updates.latest(any())).doSuspendableAnswer {
            try { awaitCancellation() } finally { cancelled = true }
        }
        model.check(true)
        runCurrent()
        selection.value = "offline"
        runCurrent()
        assertTrue(cancelled)
        assertFalse(model.notice)
        assertFalse(model.busy)
        doReturn(target).whenever(updates).latest(any())
        model.check(false)
        complete()
        assertEquals(target, model.release)
        assertFalse(model.notice)
    }

    @Test fun cancelledDownloadNeverEnablesInstallation() = runTest(main.dispatcher) {
        discover()
        whenever(updates.download(eq(target), any())).doSuspendableAnswer { awaitCancellation() }
        model.download()
        runCurrent()
        assertNotNull(model.progress.value)
        model.cancelDownload()
        complete()
        model.install { fail("cancelled download opened installer") }
        assertFalse(model.busy)
        assertNull(model.progress.value)
        assertFalse(model.downloaded)
        verifyNoInteractions(backup)
    }

    @Test fun missingPermissionOnlyOpensSystemSettings() = runTest(main.dispatcher) {
        discover()
        model.download()
        complete()
        whenever(pm.canRequestPackageInstalls()).thenReturn(false)
        val actions = mutableListOf<Intent>()
        model.install { actions.add(it) }
        complete()
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, actions.single().action)
        assertEquals("package:com.companion.cc", actions.single().dataString)
        verifyNoInteractions(backup)
        verify(updates, never()).installer(any())
    }
    @Test fun failedRecheckDiscardsDownloadBeforeBackup() = runTest(main.dispatcher) {
        discover()
        model.download()
        complete()
        whenever(updates.installer(target)).doSuspendableAnswer { throw UpdateRejected("签名不一致") }
        model.install { fail("invalid package opened installer") }
        complete()
        assertFalse(model.downloaded)
        assertEquals("签名不一致", model.status)
        verifyNoInteractions(backup)
    }

    @Test fun failedBackupBlocksInstallAndSuccessfulRetryLaunchesExactlyOnce() = runTest(main.dispatcher) {
        discover()
        model.download()
        complete()
        whenever(updates.installer(target)).thenReturn(installer)
        var saves = 0
        whenever(backup.save()).doSuspendableAnswer {
            if (++saves == 1) throw BackupStorageException("空间不足")
        }
        val launches = mutableListOf<Intent>()
        model.install { launches.add(it) }
        complete()
        assertTrue(launches.isEmpty())
        assertTrue(model.status.contains("暂停安装"))
        model.install { launches.add(it) }
        complete()
        assertEquals(2, saves)
        assertEquals(listOf(installer), launches)
    }
}
