package com.companion.cc.data.backup

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Public pre-update backup entry point used by the update flow. Always throws
 * [BackupException] on failure so the caller refuses to install.
 */
@Singleton
class UpgradeBackup @Inject constructor(
    private val manager: LocalBackupManager
) {
    suspend fun save() {
        try {
            manager.saveUpgradeBackup()
        } catch (error: CancellationException) {
            throw error
        } catch (error: BackupException) {
            throw error
        } catch (error: Exception) {
            throw BackupException("更新前备份失败，已暂停安装", error)
        }
    }
}