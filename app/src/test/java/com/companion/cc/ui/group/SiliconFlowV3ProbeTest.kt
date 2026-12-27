package com.companion.cc.ui.group

import com.companion.cc.data.remote.model.ChatRequest
import com.google.gson.Gson
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SiliconFlowV3ProbeTest {
    @Test fun liveSyntheticRoundTrip() {
        assumeTrue("live probe not enabled", System.getenv("SYLORA_V3_LIVE") == "1")
        val credential = System.getenv("SYLORA_V3_API_KEY")
        assumeTrue("no probe credential configured", !credential.isNullOrBlank())
        runProbe(credential!!, offline = false)
    }

    @Test fun offlineRehearsal() = runProbe("synthetic-offline", offline = true)

    private fun runProbe(credential: String, offline: Boolean) {
        val turns = AtomicInteger()
        val gson = Gson()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).addInterceptor { chain ->
                val request = chain.request()
                check(request.url.toString() == "https://api.siliconflow.cn/v1/chat/completions" && request.method == "POST")
                val body = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
                val chat = gson.fromJson(body, ChatRequest::class.java)
                check(chat.model == "deepseek-ai/DeepSeek-V3" && chat.stream)
                // A repeated private call cannot consume the public turn's network allowance.
                when (turns.incrementAndGet()) {
                    1 -> check("铜铃七" in body && "雾灯小组" !in body && "苔邮筒" !in body)
                    2 -> check("铜铃七" !in body && "雾灯小组" in body && "苔邮筒" in body)
                    else -> error("probe request budget exhausted")
                }
                chain.proceed(request)
            }.apply {
                if (offline) addInterceptor { chain ->
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("data: {\"choices\":[{\"delta\":{\"content\":\"金黄的叶子真好看。\"}}]}\n\ndata: [DONE]\n\n"
                            .toResponseBody("text/event-stream".toMediaType())).build()
                }
            }.build()
        try {
            GroupPrivateRoundTripTest().syntheticProviderRoundTrip(client, credential)
            assertEquals(2, turns.get())
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }
}
