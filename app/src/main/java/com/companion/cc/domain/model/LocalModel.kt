package com.companion.cc.domain.model

data class LocalModel(
    val id: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val contextSize: Int,
    val importedAt: Long
)
