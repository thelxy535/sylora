package com.companion.cc.domain.manager

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Normalize only known provider roots. A proxy path and port are part of the user's selection. */
internal fun normalizeApiBaseUrl(value: String): String {
    val url = value.trim().toHttpUrlOrNull()
    require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null) {
        "请输入完整的 HTTPS 服务地址，不含用户名、密码、查询参数或片段。"
    }
    val base = url.toString().trimEnd('/')
    return when {
        url.encodedPath != "/" -> base
        url.host == "api.siliconflow.cn" || url.host == "api.openai.com" || url.host == "api.deepseek.com" -> "$base/v1"
        else -> base
    }
}

internal fun bearerAuthorization(apiKey: String?): String {
    val key = apiKey?.trim()
    require(!key.isNullOrEmpty() && key.all { it in '!'..'~' }) { "请检查 API Key，不应包含空格或换行。" }
    return "Bearer $key"
}
