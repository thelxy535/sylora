package com.companion.cc.data.backup

import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * File-backed backup directory (app-private). Archives are written atomically
 * (temp file, fsync, rename) and each archive has a small metadata sidecar.
 * Pure JVM so store/prune/trash listing behaviour is unit testable.
 */
class BackupFileStore(private val root: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun write(name: String, content: String, meta: BackupMeta): BackupMeta {
        if (!BackupPolicy.safeArchiveName(name)) throw BackupStorageException("备份文件名无效")
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > BackupFormat.MAX_ARCHIVE_BYTES) {
            throw BackupStorageException("备份文件过大")
        }
        root.mkdirs()
        val target = File(root, name)
        atomicWrite(target, bytes)
        val stored = meta.copy(name = name, sizeBytes = bytes.size.toLong())
        try {
            atomicWrite(
                metaFile(name),
                json.encodeToString(BackupMeta.serializer(), stored).toByteArray(Charsets.UTF_8)
            )
        } catch (error: Exception) {
            target.delete()
            throw BackupStorageException("无法写入备份索引", error)
        }
        return stored
    }

    fun list(): List<BackupMeta> {
        val files = root.listFiles { file -> file.isFile && file.name.endsWith(".sylora") } ?: return emptyList()
        return files.mapNotNull { file -> runCatching { readMeta(file) }.getOrNull() }
            .filter { it.ownerId.isNotBlank() }
            .sortedByDescending { it.createdAt }
    }

    fun listOfKind(kind: String): List<BackupMeta> = list().filter { it.kind == kind }

    fun readArchive(name: String): String {
        if (!BackupPolicy.safeArchiveName(name)) throw BackupStorageException("备份文件名无效")
        val file = File(root, name)
        if (!file.isFile) throw BackupStorageException("备份文件不存在")
        if (file.length() > BackupFormat.MAX_ARCHIVE_BYTES) throw BackupStorageException("备份文件过大")
        return try {
            file.readText(Charsets.UTF_8)
        } catch (error: Exception) {
            throw BackupStorageException("无法读取备份文件", error)
        }
    }

    fun exists(name: String): Boolean =
        BackupPolicy.safeArchiveName(name) && File(root, name).isFile

    fun delete(name: String): Boolean {
        if (!BackupPolicy.safeArchiveName(name)) return false
        if (!File(root, name).delete()) return false
        metaFile(name).delete()
        return true
    }

    fun prune(kind: String, keep: Int, ownerId: String) {
        if (keep < 1) return
        listOfKind(kind)
            .filter { it.ownerId == ownerId }
            .drop(keep)
            .forEach { delete(it.name) }
    }

    fun freeBytes(): Long = root.usableSpace

    private fun metaFile(name: String) = File(root, "$name.json")

    private fun readMeta(file: File): BackupMeta {
        val metaFile = metaFile(file.name)
        if (metaFile.isFile) {
            val meta = json.decodeFromString(BackupMeta.serializer(), metaFile.readText(Charsets.UTF_8))
            if (meta.name != file.name) throw BackupStorageException("备份索引与文件不匹配")
            return meta
        }
        return BackupMeta(
            name = file.name,
            kind = file.name.substringBefore('-', BackupPolicy.KIND_AUTO),
            createdAt = file.lastModified(),
            ownerId = "",
            protection = "unknown",
            sizeBytes = file.length()
        )
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temp = File(root, ".tmp-${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            if (target.exists() && !target.delete()) {
                throw BackupStorageException("无法替换旧的备份文件")
            }
            if (!temp.renameTo(target)) {
                throw BackupStorageException("无法写入备份文件")
            }
        } catch (error: BackupStorageException) {
            throw error
        } catch (error: Exception) {
            throw BackupStorageException("无法写入备份文件", error)
        } finally {
            temp.delete()
        }
        restrictToOwner(target)
    }

    private fun restrictToOwner(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }
}