package com.companion.cc.domain.inference

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Process-wide native work, including prefill, benchmarks and non-chat generation. */
internal class InferenceWorkload {
    private val active = MutableStateFlow(0)
    val sessions = active.asStateFlow()

    suspend fun <T> duringGeneration(block: suspend () -> T): T {
        active.update { it + 1 }
        return try {
            block()
        } finally {
            active.update { it - 1 }
        }
    }
}

internal val localInferenceWorkload = InferenceWorkload()
