package com.companion.cc.data.backup

import com.companion.cc.data.privacy.PrivacyPreferences
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ExportData
import com.companion.cc.domain.usecase.ExportDataUseCase
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Writes automatic (periodic / pre-update) snapshots and manual exports.
 *
 * Automatic snapshots are always device-key encrypted: closing encryption can
 * never silently downgrade them to plaintext. Every operation re-reads the
 * current owner and only lists/prunes/deletes entries owned by that account.
 * A snapshot is read back and decoded before it counts as successful.
 */
@Singleton
class LocalBackupManager @Inject constructor(
    private val exportDataUseCase: ExportDataUseCase,
    private val codec: BackupCodec,
    private val store: LocalBackupStore,
    private val preferences: PrivacyPreferences,
    private val currentUserProvider: CurrentUserProvider
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Periodic local snapshot; returns metadata only after a verified write. */
    suspend fun backupNow(): BackupMeta = withContext(Dispatchers.IO) {
        createBackup(BackupPolicy.KIND_AUTO)
    }

    /** Pre-upgrade snapshot: always verified, never prunes the previous one first. */
    suspend fun saveUpgradeBackup(): BackupMeta = withContext(Dispatchers.IO) {
        createBackup(BackupPolicy.KIND_UPGRADE)
    }

    /**
     * Builds an archive for explicit user export; never written to local
     * storage. Captures the owner before export and re-checks it afterwards.
     */
    suspend fun createManualArchive(
        password: CharArray?,
        useDeviceKey: Boolean
    ): ManualArchive = withContext(Dispatchers.IO) {
        val ownerId = currentUserProvider.requireUserId()
        val exportJson = exportDataUseCase()
        val exportData = decodeExport(exportJson)
        ensureOwnership(ownerId, exportData.userId, "导出")

        val createdAt = System.currentTimeMillis()
        val protection = when {
            password != null && password.isNotEmpty() -> BackupFormat.PROTECTION_PASSWORD
            useDeviceKey -> BackupFormat.PROTECTION_DEVICE
            else -> BackupFormat.PROTECTION_NONE
        }
        val archive = try {
            codec.seal(
                exportJson = exportJson,
                ownerId = ownerId,
                password = password,
                useDeviceKey = useDeviceKey,
                createdAt = createdAt
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: BackupException) {
            throw error
        } catch (error: Exception) {
            throw BackupStorageException("创建导出备份失败", error)
        }

        val openPassword = if (protection == BackupFormat.PROTECTION_PASSWORD) password else null
        val opened = codec.open(archive, openPassword)
        if (!BackupPolicy.canRestoreOwner(opened.ownerId, ownerId) ||
            !BackupPolicy.canRestoreOwner(opened.ownerId, currentUserProvider.requireUserId())
        ) {
            throw BackupStorageException("导出完成后账户归属校验失败，已取消保存")
        }

        ManualArchive(
            fileName = "sylora-backup-${createdAt}.sylora",
            content = archive,
            protection = protection
        )
    }

    private suspend fun createBackup(kind: String): BackupMeta {
        val ownerId = currentUserProvider.requireUserId()
        val exportJson = exportDataUseCase()
        val exportData = decodeExport(exportJson)
        ensureOwnership(ownerId, exportData.userId, "备份")
        val createdAt = System.currentTimeMillis()

        val estimatedBytes = exportJson.length.toLong() * 2L + MIN_FREE_RESERVE_BYTES
        val freeBytes = store.freeBytes()
        if (freeBytes in 1 until estimatedBytes) {
            fail(createdAt, "存储空间不足，无法创建本地备份")
        }

        val name = BackupPolicy.archiveName(kind, createdAt)
        val archive = try {
            codec.seal(
                exportJson = exportJson,
                ownerId = ownerId,
                password = null,
                useDeviceKey = true,
                createdAt = createdAt
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: BackupException) {
            fail(createdAt, error.message ?: "本机安全密钥不可用，无法创建加密备份")
        } catch (error: Exception) {
            fail(createdAt, "创建本地备份失败：${error.message ?: "未知错误"}")
        }

        if (currentUserProvider.requireUserId() != ownerId) {
            fail(createdAt, "备份期间账户已切换，已取消写入")
        }

        val meta = BackupMeta(
            name = name,
            kind = kind,
            createdAt = createdAt,
            ownerId = ownerId,
            protection = BackupFormat.PROTECTION_DEVICE,
            messageCount = exportData.messages.size,
            characterCount = exportData.characters.size,
            memoryCapsuleCount = exportData.memoryCapsules.size
        )
        val stored = try {
            store.write(name, archive, meta)
        } catch (error: CancellationException) {
            throw error
        } catch (error: BackupException) {
            fail(createdAt, error.message ?: "无法写入本地备份")
        } catch (error: Exception) {
            fail(createdAt, "无法写入本地备份：${error.message ?: "未知错误"}")
        }

        try {
            verifyStoredArchive(name, exportJson, ownerId)
            if (currentUserProvider.requireUserId() != ownerId) {
                throw BackupStorageException("备份期间账户已切换，已删除本次备份")
            }
            store.prune(kind, BackupPolicy.retentionKeep(kind), ownerId)
            preferences.recordBackupResult(createdAt, null)
        } catch (error: CancellationException) {
            store.delete(name)
            throw error
        } catch (error: Exception) {
            store.delete(name)
            val message = error.message ?: "备份校验失败"
            fail(createdAt, message)
        }
        return stored
    }

    private fun verifyStoredArchive(name: String, expectedExportJson: String, ownerId: String) {
        val archive = store.readArchive(name)
        val opened = codec.open(archive, password = null)
        if (!BackupPolicy.canRestoreOwner(opened.ownerId, ownerId)) {
            throw BackupStorageException("备份校验失败：账户归属不一致")
        }
        val expected = json.parseToJsonElement(expectedExportJson)
        if (opened.exportData != expected) {
            throw BackupStorageException("备份校验失败：内容与导出数据不一致")
        }
        val restored = json.decodeFromJsonElement<ExportData>(opened.exportData)
        if (!BackupPolicy.isSupportedVersion(restored.version)) {
            throw BackupStorageException("备份校验失败：数据版本不受支持")
        }
    }

    private fun ensureOwnership(ownerId: String, exportedUserId: String, action: String) {
        if (!BackupPolicy.canRestoreOwner(exportedUserId, ownerId)) {
            throw BackupStorageException("${action}数据与当前账户不一致，已取消")
        }
    }

    private fun decodeExport(exportJson: String): ExportData {
        val exportData = try {
            json.decodeFromString<ExportData>(exportJson)
        } catch (error: Exception) {
            throw BackupStorageException("导出数据无法解析，已取消备份", error)
        }
        if (!BackupPolicy.isSupportedVersion(exportData.version)) {
            throw BackupStorageException("导出数据版本不受支持，已取消备份")
        }
        return exportData
    }

    private fun fail(createdAt: Long, message: String): Nothing {
        preferences.recordBackupResult(createdAt, message)
        throw BackupStorageException(message)
    }

    private companion object {
        const val MIN_FREE_RESERVE_BYTES = 4L * 1024 * 1024
    }
}

data class ManualArchive(
    val fileName: String,
    val content: String,
    val protection: String
)