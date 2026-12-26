package com.companion.cc.domain.inference

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.data.remote.api.StreamChatService
import com.companion.cc.data.remote.model.ChatRequest
import com.companion.cc.domain.manager.ApiParameters
import com.companion.cc.domain.manager.bearerAuthorization
import com.companion.cc.domain.manager.normalizeApiBaseUrl
import com.companion.cc.domain.model.StreamHttpException
import com.companion.cc.domain.model.StreamRetryPolicy
import com.companion.cc.domain.model.localReplyLimit
import com.companion.cc.domain.repository.LocalModelRepository
import com.companion.cc.domain.usage.UsageCostCalculator
import com.companion.cc.domain.usage.UsageRecord
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One selection per request. Switching it stops the request, never replays it on another backend. */
class TextGenerationRouter @Inject constructor(
    private val settings: SettingsManager,
    private val models: LocalModelRepository,
    private val engine: LocalInferenceEngine,
    private val remoteStream: StreamChatService,
    private val remoteApi: SiliconFlowApi
) {
    suspend fun stream(
        messages: List<InferenceMessage>,
        params: ApiParameters,
        userId: String?,
        characterId: String?
    ): Flow<String> {
        val selection = settings.localModelIdFlow.first()
        return flow {
            var outputLength = 0L
            var hasText = false
            val modelName: String
            val upstream = if (selection != null) {
                modelName = "local:$selection"
                localStream(selection, messages, params)
            } else {
                val config = settings.cloudConfigFlow.first()
                modelName = config.model
                val endpoint = normalizeApiBaseUrl(config.baseUrl) + "/chat/completions"
                val authorization = bearerAuthorization(config.apiKey)
                val request = request(modelName, messages, params, stream = true)
                flow {
                    check(settings.localModelIdFlow.first() == null) { "已切换到本机，请重新发送" }
                    remoteStream.streamChat(endpoint, authorization, request).collect { emit(it) }
                }.retryWhen { cause, attempt ->
                    if (outputLength > 0 || cause !is StreamHttpException ||
                        !StreamRetryPolicy.shouldRetry(cause, attempt.toInt())
                    ) return@retryWhen false
                    delay(StreamRetryPolicy.delayMillis(cause))
                    true
                }
            }
            withSelection(selection) {
                upstream.onEach { fragment ->
                    outputLength += fragment.length
                    hasText = hasText || fragment.isNotBlank()
                }.onCompletion { cause ->
                    if (userId != null && characterId != null) {
                        settings.recordUsage(UsageRecord(
                            userId = userId, characterId = characterId, feature = "chat", model = modelName,
                            inputTokens = messages.sumOf { UsageCostCalculator.estimatedTokens(it.content) },
                            outputTokens = (outputLength + 3) / 4,
                            succeeded = hasText && UsageCostCalculator.succeededForCompletion(cause)
                        ))
                    }
                }.collect { emit(it) }
                check(hasText) { "模型没有返回内容" }
            }
        }
    }

    suspend fun complete(messages: List<InferenceMessage>, params: ApiParameters): String {
        val selection = settings.localModelIdFlow.first()
        val text = withSelection(selection) {
            if (selection != null) {
                val result = StringBuilder()
                localStream(selection, messages, params).collect { result.append(it) }
                result.toString()
            } else {
                val config = settings.cloudConfigFlow.first()
                val endpoint = normalizeApiBaseUrl(config.baseUrl) + "/chat/completions"
                val request = request(config.model, messages, params, stream = false)
                remoteApi.chatCompletion(endpoint, bearerAuthorization(config.apiKey), request)
                    .choices.firstOrNull()?.message?.content
            }
        }
        return text?.takeIf { it.isNotBlank() } ?: error("模型没有返回内容")
    }

    private suspend fun <T> withSelection(id: String?, block: suspend () -> T): T = coroutineScope {
        val watcher = launch {
            settings.localModelIdFlow.collect { selected ->
                check(selected == id) { "对话模型已切换，请重新发送" }
            }
        }
        try {
            check(settings.localModelIdFlow.first() == id) { "对话模型已切换，请重新发送" }
            block()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun localStream(id: String, messages: List<InferenceMessage>, params: ApiParameters): Flow<String> {
        val model = models.getModel(id) ?: error("找不到已选本机模型，请在设置中重新导入或选择模型")
        return engine.stream(model.filePath, messages, LocalGenerationOptions(
            contextSize = model.contextSize,
            maxTokens = minOf(params.maxTokens, localReplyLimit(model.contextSize)),
            temperature = params.temperature.toFloat(),
            topP = params.topP.toFloat(),
            frequencyPenalty = params.frequencyPenalty.toFloat(),
            presencePenalty = params.presencePenalty.toFloat()
        ))
    }

    private fun request(model: String, messages: List<InferenceMessage>, params: ApiParameters, stream: Boolean) =
        ChatRequest(
            model = model, messages = messages, maxTokens = params.maxTokens,
            temperature = params.temperature.toFloat(), topP = params.topP.toFloat(),
            frequencyPenalty = params.frequencyPenalty.toFloat(), presencePenalty = params.presencePenalty.toFloat(),
            stream = stream
        )
}

internal fun conversationMessages(system: String, history: List<Map<String, String>>) =
    buildList(history.size + 1) {
        add(InferenceMessage("system", system))
        for (entry in history) add(InferenceMessage(entry["role"] ?: "user", entry["content"].orEmpty()))
    }
