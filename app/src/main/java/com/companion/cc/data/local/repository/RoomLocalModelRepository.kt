package com.companion.cc.data.local.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.companion.cc.data.local.LocalModelMemory
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.dao.LocalModelDao
import com.companion.cc.data.local.entity.LocalModelEntity
import com.companion.cc.data.local.entity.managedFile
import com.companion.cc.domain.model.LocalModel
import com.companion.cc.domain.model.localContextSizes
import com.companion.cc.domain.repository.LocalModelException
import com.companion.cc.domain.repository.LocalModelRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RoomLocalModelRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LocalModelDao,
    private val settings: SettingsManager
) : LocalModelRepository {
    private val writes = Mutex()

    override fun observeModels(): Flow<List<LocalModel>> = dao.observeModels().map { models ->
        models.map { it.toDomain() }
    }

    override suspend fun getModel(id: String): LocalModel? = dao.getModel(id)?.toDomain()

    override suspend fun importModel(
        uri: Uri,
        onProgress: (Long, Long?) -> Unit
    ): LocalModel = withContext(Dispatchers.IO) {
        writes.withLock {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw LocalModelException("请通过文件选择器打开模型。")
            val resolver = context.contentResolver
            val columns = arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME)
            var total: Long? = null
            var displayName: String? = null
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (size >= 0 && !cursor.isNull(size)) total = cursor.getLong(size).takeIf { it >= 0 }
                    if (name >= 0) displayName = cursor.getString(name)?.substringAfterLast('/')
                        ?.trim()?.take(255)?.takeIf { it.isNotEmpty() }
                }
            }
            displayName?.let { rejectSplitFileName(it) }
            val directory = File(context.filesDir, "models")
            if (!directory.isDirectory && !directory.mkdirs()) throw LocalModelException("无法创建模型目录。")
            // No other import is running. Reclaim copies left by a killed process.
            directory.listFiles { _, name -> name.endsWith(".importing") }?.forEach { it.delete() }
            total?.let { size ->
                if (size < HEADER_SIZE) throw LocalModelException("文件过小，GGUF 文件头不完整。")
                directory.requireSpace(size)
            }
            coroutineContext.ensureActive()
            val id = UUID.randomUUID().toString()
            val temporary = File(directory, ".$id.importing")
            try {
                val source = resolver.openInputStream(uri) ?: throw LocalModelException("无法读取模型，请重新选择文件。")
                val checksum = source.use { inspectModel(it, temporary, total, onProgress) }
                saveModel(directory, temporary, displayName, checksum, id)
            } finally {
                temporary.delete()
            }
        }
    }

    override suspend fun importDownload(model: CatalogModel): LocalModel = withContext(Dispatchers.IO) {
        val file = model.partialFile(context)
        // A short file is a checkpoint, not a failed checksum. Keep it for the next Range request.
        if (file.length() < model.bytes) throw LocalModelException("模型尚未下载完整，请继续下载。")
        val checksum = try {
            file.inputStream().use { inspectModel(it, null, model.bytes) { _, _ -> } }.also {
                if (it != model.sha256) throw LocalModelException("SHA-256 校验不符，请重新下载。")
            }
        } catch (error: LocalModelException) {
            file.delete()
            throw error
        }
        writes.withLock {
            val directory = File(context.filesDir, "models")
            if (!directory.isDirectory && !directory.mkdirs()) throw LocalModelException("无法创建模型目录。")
            saveModel(directory, file, model.fileName, checksum, UUID.randomUUID().toString())
        }
    }

    private suspend fun saveModel(directory: File, temporary: File, name: String?, checksum: String, id: String): LocalModel {
        val existing = dao.getBySha256(checksum)
        val entity = existing ?: LocalModelEntity(
            id = id,
            displayName = name ?: "GGUF · ${checksum.take(8)}",
            filePath = File(directory, "$id.gguf").absolutePath,
            sizeBytes = temporary.length(),
            sha256 = checksum,
            contextSize = LocalModelMemory.read(context).initialContext(temporary.length()),
            importedAt = System.currentTimeMillis()
        )
        val destination = entity.managedFile(directory)
        if (existing != null && destination.isFile && destination.length() == existing.sizeBytes) {
            temporary.delete()
            throw LocalModelException("模型库中已有相同文件：${existing.displayName}")
        }
        directory.requireSpace(0)
        coroutineContext.ensureActive()
        // The file and row must be committed together even if the caller leaves settings.
        withContext(NonCancellable) {
            if (!temporary.renameTo(destination)) throw LocalModelException("保存失败，请检查可用空间。")
            if (existing == null) {
                var inserted = false
                try {
                    dao.insert(entity)
                    inserted = true
                } finally {
                    // Restore the verified download for an offline retry. Manual imports clean up in finally.
                    if (!inserted && !destination.renameTo(temporary)) destination.delete()
                }
            }
        }
        return entity.toDomain()
    }

    override suspend fun setContextSize(id: String, contextSize: Int) {
        if (contextSize !in localContextSizes) throw LocalModelException("请选择列表中的上下文长度。")
        writes.withLock {
            if (dao.setContextSize(id, contextSize) == 0) throw LocalModelException("模型已移除，请重新导入。")
        }
    }

    override suspend fun deleteModel(id: String) = withContext(Dispatchers.IO) {
        writes.withLock {
            settings.withInactiveLocalModel(id) {
                val model = dao.getModel(id) ?: return@withInactiveLocalModel
                val file = model.managedFile(File(context.filesDir, "models"))
                withContext(NonCancellable) {
                    // Keep the row retryable if the file cannot be removed.
                    if (file.exists() && !file.delete()) throw LocalModelException("无法删除模型文件，请重试。")
                    dao.delete(id)
                }
            }
        }
    }
}

private fun LocalModelEntity.toDomain() = LocalModel(id, displayName, filePath, sizeBytes, sha256, contextSize, importedAt)

private const val HEADER_SIZE = 24
private const val GGUF_MAGIC = 0x46554747
private const val MIB = 1024L * 1024
private const val STORAGE_RESERVE = 64 * MIB

private data class GgufHeader(val tensors: Long, val metadata: Int) {
    // At least one name byte, dimension and data byte per tensor, and a key, type and value per field.
    val minimumTensorBytes = tensors * 34L
    val minimumSize = HEADER_SIZE + minimumTensorBytes + metadata * 14L
}

/** Validate the v2/v3 fixed header before writing anything. llama.cpp validates the tensors at load. */
private fun parseHeader(header: ByteArray): GgufHeader {
    val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    if (fields.int != GGUF_MAGIC) throw LocalModelException("请选择 GGUF 模型文件。")
    if (fields.int !in 2..3) throw LocalModelException("仅支持小端 GGUF v2、v3 模型。")
    val tensors = fields.long
    val metadata = fields.long
    // Reject empty/vocabulary-only files and impossible counts without allocating from untrusted sizes.
    if (tensors !in 1..Int.MAX_VALUE.toLong() || metadata !in 1..Int.MAX_VALUE.toLong()) {
        throw LocalModelException("GGUF 文件头无效，缺少模型权重或元数据。")
    }
    return GgufHeader(tensors, metadata.toInt())
}

internal fun File.requireSpace(bytes: Long) {
    val available = usableSpace - STORAGE_RESERVE
    if (available < bytes) {
        val needed = bytes / MIB + (if (bytes % MIB == 0L) 0 else 1) + STORAGE_RESERVE / MIB
        throw LocalModelException("存储空间不足，请至少保留 $needed MiB 可用空间后重试（含 64 MiB 预留）。")
    }
}

private suspend fun inspectModel(
    input: InputStream,
    temporary: File?,
    total: Long?,
    onProgress: (Long, Long?) -> Unit
): String {
    val header = ByteArray(HEADER_SIZE)
    try {
        DataInputStream(input).readFully(header)
    } catch (_: EOFException) {
        throw LocalModelException("文件过小，GGUF 文件头不完整。")
    }
    val fields = parseHeader(header)
    if (total != null && total < fields.minimumSize) throw LocalModelException("文件大小与 GGUF 文件头不符。")
    val directory = temporary?.parentFile
    if (total == null) directory?.requireSpace(fields.minimumSize)
    val jobContext = coroutineContext
    jobContext.ensureActive()
    onProgress(0, total)
    val digest = MessageDigest.getInstance("SHA-256")
    var copied = HEADER_SIZE.toLong()
    // Downloads are already private. Validate in place instead of making a second model-sized copy.
    temporary?.let { FileOutputStream(it) }.use { output ->
        output?.write(header)
        digest.update(header)
        val buffer = ByteArray(256 * 1024)
        var nextCheck = if (total == null) copied else 8 * MIB
        var lastProgress = 0L
        fun copyChunk(): Int {
            jobContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) return count
            jobContext.ensureActive()
            if (total != null && count > total - copied) throw LocalModelException("文件超过声明大小，请检查原文件。")
            if (copied >= nextCheck) {
                directory?.requireSpace(total?.minus(copied) ?: (8 * MIB))
                nextCheck = copied + 8 * MIB
            }
            output?.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            copied += count
            if (copied - lastProgress >= MIB) {
                onProgress(copied, total)
                lastProgress = copied
            }
            return count
        }
        // Inspect metadata as we copy, including on non-seekable providers. No second pass over the file.
        val metadataBytes = GgufMetadataReader(buffer, ::copyChunk).inspect(fields.metadata, fields.tensors)
        while (copyChunk() >= 0) {
            // Remaining tensor data is copied verbatim; the native loader checks its layout.
        }
        if (copied - HEADER_SIZE - metadataBytes < fields.minimumTensorBytes || total != null && copied != total) {
            throw LocalModelException("模型文件不完整，请检查原文件后重新导入。")
        }
        if (lastProgress != copied) onProgress(copied, total)
        coroutineContext.ensureActive()
        output?.fd?.sync()
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
