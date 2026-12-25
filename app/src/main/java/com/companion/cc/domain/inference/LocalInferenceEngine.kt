package com.companion.cc.domain.inference

import com.companion.cc.domain.model.LocalModel
import kotlinx.coroutines.flow.Flow

data class InferenceMessage(
    val role: String,
    val content: String
)

data class LocalGenerationOptions(
    val contextSize: Int,
    val maxTokens: Int,
    val temperature: Float,
    val topP: Float,
    val frequencyPenalty: Float,
    val presencePenalty: Float
)

data class LocalBenchmarkResult(
    val firstTextMillis: Double,
    val generatedTokens: Int,
    val tokensPerSecond: Double,
    val processPssBytes: Long
)

/**
 * On-device GGUF inference contract.
 *
 * Implementations retain at most one loaded model. `stream` emits UTF-8 text fragments;
 * cancelling its collector must stop native generation and release per-request context.
 */
interface LocalInferenceEngine {
    fun stream(
        modelPath: String,
        messages: List<InferenceMessage>,
        options: LocalGenerationOptions
    ): Flow<String>

    /** Fixed, local-only request. No conversation, usage accounting or prompt-cache reuse. */
    suspend fun benchmark(model: LocalModel): LocalBenchmarkResult

    suspend fun unload()
}
