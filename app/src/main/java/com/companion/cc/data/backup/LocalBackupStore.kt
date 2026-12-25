package com.companion.cc.data.backup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** App-private rolling directory for periodic and pre-update local backups. */
@Singleton
class LocalBackupStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = BackupFileStore(
        File(context.applicationContext.filesDir, DIRECTORY_NAME)
    )

    fun write(name: String, content: String, meta: BackupMeta): BackupMeta =
        store.write(name, content, meta)

    fun list(): List<BackupMeta> = store.list()

    fun readArchive(name: String): String = store.readArchive(name)

    fun delete(name: String): Boolean = store.delete(name)

    fun prune(kind: String, keep: Int, ownerId: String) = store.prune(kind, keep, ownerId)

    fun exists(name: String): Boolean = store.exists(name)

    fun freeBytes(): Long = store.freeBytes()

    companion object {
        const val DIRECTORY_NAME = "sylora_backups"
    }
}