package com.companion.cc.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.companion.cc.domain.repository.LocalModelException
import java.io.File

@Entity(tableName = "local_models", indices = [Index(value = ["sha256"], unique = true)])
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val contextSize: Int,
    val importedAt: Long
)

internal fun LocalModelEntity.managedFile(directory: File): File {
    val file = File(filePath)
    if (file.parentFile != directory || file.name != "$id.gguf" || file.canonicalFile != File(directory.canonicalFile, file.name)) {
        throw LocalModelException("模型路径异常，无法操作此文件。")
    }
    return file
}
