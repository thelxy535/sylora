package com.companion.cc.domain.manager

import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.remote.api.SiliconFlowApi
import com.companion.cc.domain.model.AIProvider
import com.companion.cc.domain.model.ProviderConfig
import com.companion.cc.domain.model.StreamHttpException
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** A successful /models request is required before replacing the user's working configuration. */
@Singleton
class AIProviderManager @Inject constructor(
    private val settingsManager: SettingsManager,
    private val api: SiliconFlowApi
) {
    internal suspend fun detectAndConfigureProvider(apiKey: String, baseUrl: String): ProviderConfig {
        val endpoint = normalizeApiBaseUrl(baseUrl)
        val key = apiKey.trim()
        val models = loadModels(endpoint, key)
        val selected = settingsManager.modelFlow.first().takeIf { it in models } ?: models.first()
        settingsManager.saveCloudConfig(key, endpoint, selected)
        return ProviderConfig(AIProvider.detectProvider(endpoint), selected, models)
    }

    internal suspend fun getCurrentConfig(): ProviderConfig? {
        if (settingsManager.localModelIdFlow.first() != null) return null
        val config = settingsManager.cloudConfigFlow.first()
        val key = config.apiKey?.takeIf { it.isNotBlank() } ?: return null
        val endpoint = normalizeApiBaseUrl(config.baseUrl)
        return ProviderConfig(AIProvider.detectProvider(endpoint), config.model, loadModels(endpoint, key))
    }

    private suspend fun loadModels(endpoint: String, apiKey: String): List<String> {
        check(settingsManager.localModelIdFlow.first() == null) { "本地模式不读取云端模型。" }
        val response = api.models("$endpoint/models", bearerAuthorization(apiKey))
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw StreamHttpException(response.code(), "读取模型列表失败：HTTP ${response.code()}")
        }
        val models = response.body()?.data.orEmpty().mapNotNull { item ->
            item?.id?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
        check(models.isNotEmpty()) { "服务未返回可用的模型列表。" }
        return models
    }
}
