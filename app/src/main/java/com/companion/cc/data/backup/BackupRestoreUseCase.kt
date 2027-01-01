package com.companion.cc.data.backup

import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ExportData
import com.companion.cc.domain.usecase.ExportDataUseCase
import com.companion.cc.domain.usecase.ImportDataUseCase
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Verifies an archive (format, decrypt/authentication, payload digest, schema,
 * ownership, capsule validation) before writing anything. A safety snapshot is
 * stored first; the actual writes run in one Room transaction and roll back on
 * failure, in which case the snapshot entry is discarded.
 */
@Singleton
class BackupRestoreUseCase @Inject constructor(
    private val exportDataUseCase: ExportDataUseCase,
    private val importDataUseCase: ImportDataUseCase,
    private val codec: BackupCodec,
    private val localStore: LocalBackupStore,
    private val trashStore: RestoreTrashStore,
    private val currentUserProvider: CurrentUserProvider
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun restoreArchive(
        archiveText: String,
        password: CharArray? = null,
        allowOwnerRebind: Boolean = false
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        val currentUserId = try {
            currentUserProvider.requireUserId()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure("无法读取当前账户")
        }

        val opened = try {
            if (codec.isEnvelope(archiveText)) {
                codec.open(archiveText, password)
            } else {
                legacyOpen(archiveText)
            }
        } catch (error: BackupException) {
            return@withContext RestoreOutcome.Failure(error.message ?: "备份无法读取")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure("备份无法读取：${error.message ?: "文件无效"}")
        }

        if (!allowOwnerRebind && !BackupPolicy.canRestoreOwner(opened.ownerId, currentUserId)) {
            return@withContext RestoreOutcome.Failure("备份属于其他账户，已拒绝恢复到当前账户")
        }

        val exportData = try {
            json.decodeFromJsonElement<ExportData>(opened.exportData)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure("备份内容无法解析")
        }
        if (exportData.userId.isBlank() || opened.ownerId != exportData.userId) {
            return@withContext RestoreOutcome.Failure("备份账户标识不一致")
        }
        if (!BackupPolicy.isSupportedVersion(exportData.version)) {
            return@withContext RestoreOutcome.Failure("备份数据版本不受支持：${exportData.version}")
        }

        val safetySnapshotId = try {
            createSafetySnapshot(currentUserId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure(
                "无法创建恢复前快照，已取消恢复：${error.message ?: "存储不可用"}"
            )
        }

        val imported = try {
            importDataUseCase.restoreStrict(exportData, currentUserId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            trashStore.delete(safetySnapshotId)
            return@withContext RestoreOutcome.Failure(
                "恢复失败，已回滚，原有数据未改变：${error.message ?: "数据库写入失败"}"
            )
        }

        trashStore.prune(BackupPolicy.retentionKeep(BackupPolicy.KIND_TRASH), currentUserId)
        RestoreOutcome.Success(
            messagesImported = imported.messagesImported,
            charactersImported = imported.charactersImported,
            memoryCapsulesImported = imported.memoryCapsulesImported,
            memoriesImported = imported.memoriesImported,
            skipped = imported.messagesSkipped + imported.charactersSkipped,
            rebound = imported.ownerRebound,
            safetySnapshotId = safetySnapshotId,
            groupsImported = imported.groupsImported,
            storiesImported = imported.storiesImported,
            storiesSkipped = imported.storiesSkipped
        )
    }

    suspend fun restoreLocalBackup(name: String): RestoreOutcome = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        val meta = localStore.list().firstOrNull { it.name == name }
            ?: return@withContext RestoreOutcome.Failure("本地备份不存在")
        if (!BackupPolicy.visibleTo(meta, currentUserId)) {
            return@withContext RestoreOutcome.Failure("本地备份属于其他账户")
        }
        val archive = try {
            localStore.readArchive(name)
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure("无法读取本地备份：${error.message ?: "文件损坏"}")
        }
        restoreArchive(archive, password = null)
    }

    suspend fun restoreTrash(name: String): RestoreOutcome = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        val entry = trashStore.list().firstOrNull { it.name == name }
            ?: return@withContext RestoreOutcome.Failure("回收站条目不存在")
        if (!BackupPolicy.visibleTo(entry, currentUserId)) {
            return@withContext RestoreOutcome.Failure("回收站条目属于其他账户")
        }
        val archive = try {
            trashStore.readArchive(name)
        } catch (error: Exception) {
            return@withContext RestoreOutcome.Failure("无法读取回收站快照：${error.message ?: "文件损坏"}")
        }
        val outcome = restoreArchive(archive, password = null)
        if (outcome is RestoreOutcome.Success) {
            trashStore.delete(name)
        }
        outcome
    }

    suspend fun listLocalBackups(): List<BackupMeta> = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        localStore.list().filter { BackupPolicy.visibleTo(it, currentUserId) }
    }

    suspend fun listTrash(): List<BackupMeta> = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        trashStore.listFor(currentUserId)
    }

    suspend fun deleteTrash(name: String): Boolean = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        val entry = trashStore.list().firstOrNull { it.name == name } ?: return@withContext false
        if (!BackupPolicy.visibleTo(entry, currentUserId)) return@withContext false
        trashStore.delete(name)
    }

    suspend fun deleteLocalBackup(name: String): Boolean = withContext(Dispatchers.IO) {
        val currentUserId = currentUserProvider.requireUserId()
        val meta = localStore.list().firstOrNull { it.name == name } ?: return@withContext false
        if (!BackupPolicy.visibleTo(meta, currentUserId)) return@withContext false
        localStore.delete(name)
    }

    private suspend fun createSafetySnapshot(currentUserId: String): String {
        val exportJson = exportDataUseCase()
        val current = json.decodeFromString<ExportData>(exportJson)
        if (!BackupPolicy.canRestoreOwner(current.userId, currentUserId)) {
            throw BackupStorageException("当前导出数据与登录账户不一致，已取消恢复")
        }
        if (!codec.canUseDeviceKey()) {
            throw BackupStorageException("本机安全密钥不可用，无法创建加密恢复快照")
        }
        val createdAt = System.currentTimeMillis()
        val archive = codec.seal(
            exportJson = exportJson,
            ownerId = currentUserId,
            password = null,
            useDeviceKey = true,
            createdAt = createdAt
        )
        val name = BackupPolicy.archiveName(BackupPolicy.KIND_TRASH, createdAt)
        val meta = BackupMeta(
            name = name,
            kind = BackupPolicy.KIND_TRASH,
            createdAt = createdAt,
            ownerId = currentUserId,
            protection = BackupFormat.PROTECTION_DEVICE,
            messageCount = current.messages.size,
            characterCount = current.characters.size,
            memoryCapsuleCount = current.memoryCapsules.size,
            storyCount = current.stories.size
        )
        trashStore.write(name, archive, meta)
        try {
            val saved = codec.open(trashStore.readArchive(name))
            check(saved.ownerId == currentUserId && saved.exportData == json.parseToJsonElement(exportJson)) {
                "恢复前快照校验失败"
            }
            check(currentUserProvider.requireUserId() == currentUserId) { "账户已更改" }
        } catch (error: Exception) {
            trashStore.delete(name)
            throw error
        }
        return name
    }

    private fun legacyOpen(archiveText: String): OpenedBackup {
        val exportData = json.decodeFromString<ExportData>(archiveText)
        return OpenedBackup(
            ownerId = exportData.userId,
            createdAt = 0L,
            appVersion = "",
            protection = BackupFormat.PROTECTION_NONE,
            exportData = json.parseToJsonElement(archiveText)
        )
    }
}

sealed interface RestoreOutcome {
    data class Success(
        val messagesImported: Int,
        val charactersImported: Int,
        val memoryCapsulesImported: Int,
        val memoriesImported: Int,
        val skipped: Int,
        val rebound: Boolean,
        val safetySnapshotId: String?,
        val groupsImported: Int = 0,
        val storiesImported: Int = 0,
        val storiesSkipped: Int = 0
    ) : RestoreOutcome

    data class Failure(val message: String) : RestoreOutcome
}