package com.companion.cc.data.remote.interceptor

import com.companion.cc.data.local.SettingsManager
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

class AuthInterceptor @Inject constructor(
    private val settingsManager: SettingsManager
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!original.url.encodedPath.endsWith("/chat/completions") || original.header("Authorization") != null) {
            return chain.proceed(original)
        }
        val apiKey = settingsManager.currentApiKey()

        val request = if (apiKey != null) {
            // 清理 API Key 中的空白字符（包括换行符、回车符等）
            val cleanApiKey = apiKey.trim().replace(Regex("\\s+"), "")

            chain.request().newBuilder()
                .addHeader("Authorization", "Bearer $cleanApiKey")
                .build()
        } else {
            chain.request()
        }

        return chain.proceed(request)
    }
}
