package com.companion.cc.domain.memory

import com.companion.cc.domain.inference.InferenceMessage
import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.manager.ApiParameters
import javax.inject.Inject

class ReflectionLlmClient @Inject constructor(private val router: TextGenerationRouter) {
    suspend fun reflect(source: String): String = router.complete(
        listOf(
            InferenceMessage("system", "你只输出合法 JSON。"),
            InferenceMessage("user", ReflectionPromptBuilder.build(source))
        ),
        ApiParameters(temperature = 0.3, topP = 0.8, maxTokens = 1200, frequencyPenalty = 0.0, presencePenalty = 0.0)
    )

    suspend fun complete(systemPrompt: String, userPrompt: String, maxTokens: Int = 600): String = router.complete(
        listOf(InferenceMessage("system", systemPrompt), InferenceMessage("user", userPrompt)),
        ApiParameters(temperature = 0.4, topP = 0.9, maxTokens = maxTokens, frequencyPenalty = 0.0, presencePenalty = 0.0)
    )
}
