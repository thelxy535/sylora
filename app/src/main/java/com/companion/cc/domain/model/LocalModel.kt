package com.companion.cc.domain.model

internal val localContextSizes = listOf(1024, 2048, 4096, 8192)

// Reserve room for the system prompt and recent conversation even on small phone contexts.
internal fun localReplyLimit(contextSize: Int) = contextSize / 4

data class LocalModel(
    val id: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val contextSize: Int,
    val importedAt: Long
)
