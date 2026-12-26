package com.companion.cc.data.remote.api

import com.companion.cc.data.remote.model.ChatRequest
import com.companion.cc.domain.model.StreamHttpException
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreamChatService @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson
) {
    fun streamChat(endpoint: String, authorization: String, request: ChatRequest): Flow<String> = callbackFlow {
        val call = okHttpClient.newCall(Request.Builder()
            .url(endpoint)
            .header("Authorization", authorization)
            .post(gson.toJson(request).toRequestBody("application/json".toMediaType()))
            .build())
        // awaitClose runs even when the reader is blocked waiting for the next network byte.
        launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw StreamHttpException(
                        response.code, "API 调用失败：HTTP ${response.code}",
                        response.header("Retry-After")?.toLongOrNull()
                    )
                    val source = response.body?.source() ?: error("流式响应为空")
                    val events = StreamSseParser()
                    while (!events.completed) {
                        val line = source.readUtf8Line() ?: break
                        events.accept(line)?.let { send(it) }
                    }
                    if (!events.completed) events.accept("")?.let { send(it) }
                    check(events.completed) { "流式响应缺少 [DONE] 结束标记" }
                }
                close()
            } catch (e: Exception) {
                close(e)
            }
        }
        awaitClose { call.cancel() }
    }
}
