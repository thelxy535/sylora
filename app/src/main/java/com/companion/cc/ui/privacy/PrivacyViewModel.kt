package com.companion.cc.ui.privacy

import androidx.work.await
import com.companion.cc.data.backup.BackupFormat
import com.companion.cc.data.backup.BackupMeta
import com.companion.cc.data.backup.BackupRestoreUseCase
import com.companion.cc.data.backup.LocalBackupManager
import com.companion.cc.data.backup.LocalBackupScheduler
import com.companion.cc.data.backup.ManualArchive
import com.companion.cc.data.backup.RestoreOutcome
import com.companion.cc.data.privacy.AppLockController
import com.companion.cc.data.privacy.AppLockMethod
import com.companion.cc.data.privacy.PrivacyPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import com.companion.cc.domain.identity.CurrentUserProvider

@HiltViewModel
class PrivacyViewModel @Inject constructor(
    private val preferences: PrivacyPreferences,
    private val localBackupManager: LocalBackupManager,
    private val restoreUseCase: BackupRestoreUseCase,
    private val scheduler: LocalBackupScheduler,
    private val appLock: AppLockController,
    private val users: CurrentUserProvider
) : ViewModel() {

    val appLockEnabled = preferences.appLockEnabled
    val appLockMethod = preferences.appLockMethod
    val hideNotificationContent = preferences.hideNotificationContent
    val periodicBackupEnabled = preferences.periodicBackupEnabled
    val lastBackupError = preferences.lastBackupError

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _backups = MutableStateFlow<List<BackupMeta>>(emptyList())
    val backups: StateFlow<List<BackupMeta>> = _backups.asStateFlow()

    private val _trash = MutableStateFlow<List<BackupMeta>>(emptyList())
    val trash: StateFlow<List<BackupMeta>> = _trash.asStateFlow()

    private val _pendingExport = MutableStateFlow<ManualArchive?>(null)
    val pendingExport: StateFlow<ManualArchive?> = _pendingExport.asStateFlow()

    private val _pendingRestore = MutableStateFlow<String?>(null)
    val pendingRestore: StateFlow<String?> = _pendingRestore.asStateFlow()

    private var account: String? = null
    private var documentRequested = false

    init {
        viewModelScope.launch {
            users.userId.collectLatest { owner ->
                account = owner
                _backups.value = emptyList()
                _trash.value = emptyList()
                _message.value = null
                consumePendingExport()
                clearPendingRestore()
                // WorkManager and the pre-install snapshot can change the list while settings stays open.
                preferences.lastBackupAt.collectLatest { refreshSuspend() }
            }
        }
    }

    fun isAppLockAvailable(): Boolean = appLock.canEnable()

    fun setAppLockEnabled(enabled: Boolean) {
        if (enabled && !appLock.canEnable()) {
            _message.value = "请先在系统设置中设置锁屏密码或生物识别，再开启应用锁"
            return
        }
        preferences.setAppLockEnabled(enabled)
        _message.value = if (enabled) "应用锁已开启，回到应用时需要系统身份验证" else "应用锁已关闭"
    }

    fun setAppLockMethod(method: AppLockMethod) {
        preferences.setAppLockMethod(method)
    }

    fun setHideNotificationContent(hidden: Boolean) {
        preferences.setHideNotificationContent(hidden)
        _message.value = if (hidden) "通知只显示通用内容，并在锁屏上隐藏" else "通知将显示消息内容"
    }

    fun setPeriodicBackupEnabled(enabled: Boolean) {
        if (_busy.value || enabled == periodicBackupEnabled.value) return
        _busy.value = true
        preferences.setPeriodicBackupEnabled(enabled)
        viewModelScope.launch {
            try {
                scheduler.sync().await()
                _message.value = if (enabled) "已安排每 24 小时本地加密备份" else "已停止定期本地备份"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The worker also checks this flag, so a failed cancellation cannot enable backups.
                preferences.setPeriodicBackupEnabled(false)
                _message.value = if (enabled) "无法安排定期备份，请稍后重试" else "已关闭备份，系统任务暂未移除"
            } finally {
                _busy.value = false
            }
        }
    }

    fun backupNow() {
        launchAction {
            val meta = localBackupManager.backupNow()
            buildString {
                append("本地备份完成：${meta.messageCount} 条消息、${meta.characterCount} 个角色")
                if (meta.storyCount > 0) append("、${meta.storyCount} 部故事")
            }
        }
    }

    fun exportEncrypted(passphrase: String) {
        if (passphrase.length < BackupFormat.MIN_PASSWORD_LENGTH || passphrase.isBlank()) {
            reportError("口令至少需要 ${BackupFormat.MIN_PASSWORD_LENGTH} 位，不能全为空白")
            return
        }
        export(passphrase)
    }

    fun exportPlain() = export(null)

    private fun export(passphrase: String?) {
        if (_pendingExport.value != null) return
        launchAction {
            val password = passphrase?.toCharArray()
            try {
                val archive = localBackupManager.createManualArchive(password, useDeviceKey = false)
                check(users.requireUserId() == actionOwner && account == actionOwner) { "账户已更改" }
                _pendingExport.value = archive
                if (password == null) "已生成明文备份，请选择保存位置" else "已生成加密备份，请选择保存位置"
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    fun requestDocument(): Boolean {
        if (documentRequested || _pendingExport.value == null) return false
        documentRequested = true
        return true
    }

    fun saveDocument(write: (String) -> Unit) {
        if (!documentRequested) return
        val export = _pendingExport.value ?: return
        consumePendingExport()
        launchAction {
            withContext(Dispatchers.IO) { write(export.content) }
            "备份已保存"
        }
    }

    fun prepareRestore(read: () -> String) {
        launchAction {
            val text = withContext(Dispatchers.IO) { read() }
            check(users.requireUserId() == account && account == actionOwner) { "账户已更改" }
            _pendingRestore.value = text
            "请核对备份来源后恢复"
        }
    }

    fun clearPendingRestore() {
        _pendingRestore.value = null
        _message.value = null
    }

    fun restoreArchive(archiveText: String, passphrase: String?, migrate: Boolean) {
        if (archiveText !== _pendingRestore.value) return
        _pendingRestore.value = null
        val password = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
        launchAction(refresh = true) {
            try {
                val outcome = restoreUseCase.restoreArchive(archiveText, password, allowOwnerRebind = migrate)
                outcomeMessage(outcome)
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    fun restoreLocalBackup(name: String) {
        launchAction(refresh = true) { outcomeMessage(restoreUseCase.restoreLocalBackup(name)) }
    }

    fun restoreTrash(name: String) {
        launchAction(refresh = true) { outcomeMessage(restoreUseCase.restoreTrash(name)) }
    }

    fun deleteBackup(name: String) {
        launchAction(refresh = true) {
            if (restoreUseCase.deleteLocalBackup(name)) "本地备份已删除" else "无法删除该备份"
        }
    }

    fun deleteTrash(name: String) {
        launchAction(refresh = true) {
            if (restoreUseCase.deleteTrash(name)) "回收站快照已删除" else "无法删除该快照"
        }
    }

    fun reportError(message: String) {
        _message.value = message
    }

    fun consumePendingExport() {
        documentRequested = false
        _pendingExport.value = null
        _message.value = null
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun outcomeMessage(outcome: RestoreOutcome): String = when (outcome) {
        is RestoreOutcome.Success -> buildString {
            append("恢复完成：${outcome.messagesImported} 条消息、${outcome.charactersImported} 个角色")
            if (outcome.storiesImported > 0) append("、${outcome.storiesImported} 部故事")
            if (outcome.groupsImported > 0) append("、${outcome.groupsImported} 个群聊")
            if (outcome.memoryCapsulesImported > 0) {
                append("、${outcome.memoryCapsulesImported} 个记忆胶囊，新增 ${outcome.memoriesImported} 条记忆")
            }
            if (outcome.skipped > 0) append("；跳过已存在的消息或角色 ").append(outcome.skipped).append(" 条")
            if (outcome.storiesSkipped > 0) {
                append("；跳过本机已有的故事 ").append(outcome.storiesSkipped).append(" 部")
            }
            if (outcome.rebound) append("；已迁移到当前本地身份")
            outcome.safetySnapshotId?.let { append("；恢复前数据已放入回收站") }
        }
        is RestoreOutcome.Failure -> outcome.message
    }

    private var actionOwner: String? = null
    private fun launchAction(refresh: Boolean = false, block: suspend () -> String) {
        if (_busy.value) return
        val owner = account ?: return reportError("正在读取当前账户，请稍后重试")
        actionOwner = owner
        _busy.value = true
        viewModelScope.launch {
            try {
                val result = try {
                    check(users.requireUserId() == owner) { "账户已更改" }
                    block()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    error.message ?: "操作失败"
                }
                if (account == owner) {
                    _message.value = result
                    if (refresh) refreshSuspend()
                } else {
                    consumePendingExport()
                    clearPendingRestore()
                }
            } finally {
                actionOwner = null
                _busy.value = false
            }
        }
    }

    private suspend fun refreshSuspend() {
        val owner = account ?: return
        try {
            val backups = restoreUseCase.listLocalBackups()
            val trash = restoreUseCase.listTrash()
            if (owner == account) {
                _backups.value = backups.filter { it.ownerId == owner }
                _trash.value = trash.filter { it.ownerId == owner }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            _message.value = "暂时无法读取备份列表"
        }
    }
}