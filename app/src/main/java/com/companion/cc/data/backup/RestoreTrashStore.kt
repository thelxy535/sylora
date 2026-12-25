package com.companion.cc.data.backup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Restore recycle bin: a snapshot of the live data is written before a restore
 * overwrites it, so the user can undo a restore. Entries are device-key
 * encrypted, never plaintext, and are only visible to their owning account.
 */
@Singleton
class RestoreTrashStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = BackupFileStore(
        File(context.applicationContext.filesDir, DIRECTORY_NAME)
    )

    fun write(name: String, content: String, meta: BackupMeta): BackupMeta =
        store.write(name, content, meta)

    fun list(): List<BackupMeta> = store.list().filter { it.kind == BackupPolicy.KIND_TRASH }

    fun listFor(currentUserId: String): List<BackupMeta> =
        list().filter { BackupPolicy.visibleTo(it, currentUserId) }

    fun readArchive(name: String): String = store.readArchive(name)

    fun delete(name: String): Boolean = store.delete(name)

    fun prune(keep: Int, ownerId: String) =
        store.prune(BackupPolicy.KIND_TRASH, keep, ownerId)

    companion object {
        const val DIRECTORY_NAME = "sylora_restore_trash"
    }
}