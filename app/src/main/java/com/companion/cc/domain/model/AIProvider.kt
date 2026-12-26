package com.companion.cc.domain.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** For presentation only. Provider detection must never decide where to send credentials. */
enum class AIProvider(val displayName: String, private val host: String) {
    SILICONFLOW("SiliconFlow", "api.siliconflow.cn"),
    OPENAI("OpenAI", "api.openai.com"),
    ANTHROPIC("Anthropic (Claude)", "api.anthropic.com"),
    ZHIPU("智谱AI (GLM)", "open.bigmodel.cn"),
    DEEPSEEK("DeepSeek", "api.deepseek.com"),
    MOONSHOT("月之暗面 (Kimi)", "api.moonshot.cn"),
    ALIBABA("阿里云百炼 (Qwen)", "dashscope.aliyuncs.com"),
    GOOGLE("Google (Gemini)", "generativelanguage.googleapis.com"),
    MISTRAL("Mistral AI", "api.mistral.ai"),
    BAIDU("百度 (文心一言)", "aip.baidubce.com"),
    CUSTOM("自定义", "");

    companion object {
        fun detectProvider(baseUrl: String): AIProvider {
            val host = baseUrl.toHttpUrlOrNull()?.host ?: return CUSTOM
            return entries.firstOrNull { it.host == host } ?: CUSTOM
        }
    }
}

/** One DataStore snapshot. Deliberately not a data class: never include the credential in toString(). */
internal class CloudConfig(val apiKey: String?, val baseUrl: String, val model: String)

internal data class ProviderConfig(
    val provider: AIProvider,
    val selectedModel: String,
    val availableModels: List<String>
)
